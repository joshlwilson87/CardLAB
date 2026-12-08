package com.cardlab.android

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.cardlab.audioengine.ICompanionStatus
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal const val COMPANION_AUDIO_LIMIT = 128L * 1024 * 1024

internal data class CompanionAudioStatus(val state: Long, val bytes: Long, val total: Long?) {
    companion object {
        fun parse(values: LongArray): CompanionAudioStatus {
            require(values.size == 3)
            val (state, bytes, rawTotal) = values
            require(state in 0L..4L && bytes in 0L..COMPANION_AUDIO_LIMIT)
            require(rawTotal == -1L || rawTotal in bytes..COMPANION_AUDIO_LIMIT)
            if (state == 2L) require(bytes > 0 && rawTotal == bytes)
            return CompanionAudioStatus(state, bytes, rawTotal.takeIf { it >= 0 })
        }
    }
}

internal fun copyCompanionResult(input: InputStream, output: OutputStream, expected: Long, active: () -> Unit) {
    require(expected in 1L..COMPANION_AUDIO_LIMIT)
    val buffer = ByteArray(32 * 1024)
    var copied = 0L
    while (true) {
        active()
        val count = input.read(buffer)
        active()
        if (count == -1) break
        check(count > 0 && count.toLong() <= expected - copied) { "Invalid companion audio length." }
        output.write(buffer, 0, count)
        copied += count
    }
    check(copied == expected) { "Incomplete companion audio." }
    output.flush()
}

/**
 * Explicitly selected, authorised direct-source client.
 * One bounded worker; Binder calls are synchronous and cannot be forcibly interrupted by coroutine timeout.
 */
internal object CompanionAudioClient {
    private val busy = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    suspend fun acquire(
        context: Context,
        expectedSigners: Set<String>,
        source: String,
        approvedUrl: String,
        destination: File,
        checkActive: () -> Unit = {},
        progress: (Long, Long?) -> Unit,
    ) {
        checkActive()
        require(source in setOf("commons", "archive", "direct"))
        require(approvedUrl.length in 1..4096)
        check(busy.compareAndSet(false, true)) { "Companion is busy." }
        var created = false
        var completed = false
        try {
            withContext(Dispatchers.Main.immediate) {
                val app = context.applicationContext
                val intent = requireNotNull(CompanionStatusClient.verifiedIntent(app, expectedSigners)) {
                    "Trusted companion unavailable."
                }
                val lost = AtomicBoolean(false)
                var bound = false
                var connection: ServiceConnection? = null
                try {
                    val binder = withTimeout(5000L) {
                        suspendCancellableCoroutine<IBinder?> { continuation ->
                            val callback = object : ServiceConnection {
                                override fun onServiceConnected(name: ComponentName, service: IBinder) {
                                    if (continuation.isActive) continuation.resume(
                                        service.takeIf { name == intent.component }
                                    )
                                }
                                private fun disconnected() {
                                    lost.set(true)
                                    if (continuation.isActive) continuation.resume(null)
                                }
                                override fun onServiceDisconnected(name: ComponentName) = disconnected()
                                override fun onBindingDied(name: ComponentName) = disconnected()
                                override fun onNullBinding(name: ComponentName) = disconnected()
                            }
                            connection = callback
                            bound = runCatching { app.bindService(intent, callback, Context.BIND_AUTO_CREATE) }
                                .getOrDefault(false)
                            if (!bound && continuation.isActive) continuation.resume(null)
                        }
                    } ?: error("Companion connection failed.")
                    withContext(worker) {
                        val endpoint = ICompanionStatus.Stub.asInterface(binder)
                        fun trusted() {
                            checkActive()
                            check(!lost.get() && binder.isBinderAlive &&
                                CompanionStatusClient.verifiedIntent(app, expectedSigners) != null) {
                                "Trusted companion disconnected."
                            }
                        }
                        var jobId: String? = null
                        try {
                            withTimeout(9 * 60_000L) {
                                trusted()
                                check(endpoint.protocolVersion() == 2 && endpoint.supportsAudioImport()) {
                                    "Companion acquisition unavailable."
                                }
                                if (source == "direct") {
                                    check(runCatching { endpoint.supportsDirectAudio() }.getOrDefault(false)) {
                                        "Update the trusted Audio Engine to use this direct file source."
                                    }
                                }
                                val id = endpoint.startAuthorizedAudio(source, approvedUrl)
                                jobId = id
                                check(id.matches(Regex("[0-9a-f-]{36}"))) { "Invalid companion job." }
                                var ready: CompanionAudioStatus? = null
                                while (ready == null) {
                                    currentCoroutineContext().ensureActive()
                                    checkActive()
                                    check(!lost.get() && binder.isBinderAlive) { "Companion disconnected." }
                                    val status = CompanionAudioStatus.parse(endpoint.audioStatus(id))
                                    when (status.state) {
                                        1L -> { progress(status.bytes, status.total); delay(350) }
                                        2L -> ready = status
                                        3L -> throw CompanionSourceFailure(runCatching { endpoint.audioFailureCode(id) }.getOrDefault(0))
                                        else -> error("Companion acquisition failed.")
                                    }
                                }
                                trusted()
                                val descriptor = requireNotNull(endpoint.takeAudio(id)) { "Companion result unavailable." }
                                ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
                                    check(descriptor.statSize == ready.bytes) { "Invalid companion result size." }
                                    check(destination.createNewFile()) { "Audio destination already exists." }
                                    created = true
                                    val coroutine = currentCoroutineContext()
                                    destination.outputStream().use { output ->
                                        copyCompanionResult(input, output, ready.bytes) {
                                            coroutine.ensureActive()
                                            checkActive()
                                            check(!lost.get()) { "Companion disconnected." }
                                        }
                                    }
                                    progress(ready.bytes, ready.bytes)
                                }
                            }
                        } finally {
                            jobId?.let { runCatching { endpoint.cancelAudio(it) } }
                        }
                    }
                } finally {
                    if (bound) connection?.let { runCatching { app.unbindService(it) } }
                }
            }
            checkActive()
            completed = true
        } finally {
            if (!completed && created) destination.delete()
            busy.set(false)
        }
    }
}
