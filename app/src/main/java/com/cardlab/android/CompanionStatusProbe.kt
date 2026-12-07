package com.cardlab.android

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import com.cardlab.audioengine.ICompanionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** One-shot status probe. Always releases the binding; never grants file access. */
internal object CompanionStatusProbe {
    private val busy = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor()

    private suspend fun readBounded(context: Context, signers: Set<String>, binder: IBinder): Boolean? =
        suspendCancellableCoroutine { continuation ->
            if (!busy.compareAndSet(false, true)) {
                continuation.resume(null)
            } else {
                worker.execute {
                    try {
                        val result = CompanionStatusClient.readStatus(
                            context, signers, ICompanionStatus.Stub.asInterface(binder)
                        )
                        if (continuation.isActive) continuation.resume(result)
                    } finally {
                        busy.set(false)
                    }
                }
            }
        }

    suspend fun query(context: Context, expectedSigners: Set<String>): Boolean? =
        withContext(Dispatchers.Main.immediate) {
            val app = context.applicationContext
            val intent = CompanionStatusClient.verifiedIntent(app, expectedSigners)
                ?: return@withContext null
            var bound = false
            var connection: ServiceConnection? = null
            try {
                withTimeoutOrNull(5000L) {
                    val binder = suspendCancellableCoroutine<IBinder?> { continuation ->
                        val callback = object : ServiceConnection {
                            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                                if (continuation.isActive) continuation.resume(
                                    if (name == intent.component) service else null
                                )
                            }
                            override fun onServiceDisconnected(name: ComponentName) {
                                if (continuation.isActive) continuation.resume(null)
                            }
                            override fun onBindingDied(name: ComponentName) {
                                if (continuation.isActive) continuation.resume(null)
                            }
                            override fun onNullBinding(name: ComponentName) {
                                if (continuation.isActive) continuation.resume(null)
                            }
                        }
                        connection = callback
                        bound = runCatching {
                            app.bindService(intent, callback, Context.BIND_AUTO_CREATE)
                        }.getOrDefault(false)
                        if (!bound && continuation.isActive) continuation.resume(null)
                    } ?: return@withTimeoutOrNull null
                    readBounded(app, expectedSigners, binder)
                }
            } finally {
                if (bound) connection?.let { runCatching { app.unbindService(it) } }
            }
        }
}
