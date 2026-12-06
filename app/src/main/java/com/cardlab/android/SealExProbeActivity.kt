package com.cardlab.android

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.sanshiro.sealEx.IDownloadCallback
import com.sanshiro.sealEx.IExternalDownloadService
import java.io.File
import java.net.URI
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Isolated sequential acquisition diagnostic. No accounts or automatic publication. */
class SealExProbeActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var destroyed = false
    @Volatile private var remote: IExternalDownloadService? = null
    // State below is main-thread confined.
    private var bound = false
    private var connected by mutableStateOf(false)
    private var busy by mutableStateOf(false)
    private var status by mutableStateOf("Connect to SealEx first.")
    private var task: String? = null
    private var submitting = false
    private var importing = false
    private var batch: List<String> = emptyList()
    private var index = 0
    private var stopping by mutableStateOf(false)
    private var timeout: Job? = null
    private val reports = mutableStateListOf<String>()
    private var sessionNumber = 0
    private val early = ArrayDeque<Event>()
    private data class Event(val id: String, val type: String, val data: String = "")
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        status = if (granted) "Audio access granted. Start the test." else "Audio access denied; automatic file handoff cannot be tested."
    }
    private fun mediaPermission() = if (Build.VERSION.SDK_INT >= 33)
        Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    private val callback = object : IDownloadCallback.Stub() {
        override fun onInfoFetched(taskId: String, infoJson: String) = receive(Event(taskId, "info"))
        override fun onProgress(taskId: String, progress: Float, progressText: String) =
            receive(Event(taskId, "progress", if (progress.isFinite() && progress in 0f..1f) "${(progress * 100).toInt()}%" else "working"))
        override fun onCompleted(taskId: String, resultJson: String) =
            receive(Event(taskId, "complete", resultJson.take(65_536)))
        override fun onError(taskId: String, errorMessage: String) = receive(Event(taskId, "error"))
        override fun onCanceled(taskId: String) = receive(Event(taskId, "canceled"))
    }
    private fun receive(event: Event) = runOnUiThread {
        if (!destroyed) {
            if (submitting && task == null) {
                if (early.size >= 64) early.removeFirst()
                early.addLast(event)
            } else handle(event)
        }
    }
    private fun handle(event: Event) {
        if (event.id != task || importing) return
        when (event.type) {
            "info" -> status = "Metadata received."
            "progress" -> status = "Acquisition: ${event.data}"
            "error", "canceled" -> {
                status = if (event.type == "error") "SealEx reported an acquisition error. Check its own task screen." else "Acquisition canceled."
                task = null
                finishItem(if (event.type == "error") "FAIL: acquisition error; inspect SealEx." else "Canceled.")
            }
            "complete" -> {
                importing = true
                timeout?.cancel()
                task = null
                status = "Completion callback received. Checking automatic file access."
                lifecycleScope.launch {
                    try {
                        val report = withContext(Dispatchers.IO) { prepareResult(event.data) }
                        finishItem(report)
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: ProbeFailure) { finishItem("FAIL: " + (e.message ?: "File handoff failed.")) }
                    catch (_: Exception) { finishItem("FAIL: completion received, but CardLAB audio preparation failed.") }
                }
            }
        }
    }
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (destroyed) return
            val service = IExternalDownloadService.Stub.asInterface(binder)
            remote = service
            worker.execute {
                val ok = runCatching { service.registerCallback(callback) }.isSuccess
                runOnUiThread {
                    if (!destroyed && remote === service) {
                        connected = ok
                        status = if (ok) "Connected. Callback registered." else "Callback registration failed."
                    }
                }
            }
        }
        override fun onServiceDisconnected(name: ComponentName) = lost()
        override fun onBindingDied(name: ComponentName) = lost()
        override fun onNullBinding(name: ComponentName) = lost()
        private fun lost() {
            remote = null; connected = false
            stopping = true
            if (!importing) { timeout?.cancel(); busy = false; task = null; submitting = false; early.clear(); sessionNumber++ }
            status = "SealEx connection lost or unavailable. Close and reopen the probe. No automatic retry."
        }
    }
    private fun connect() {
        if (bound || destroyed) return
        val intent = Intent("com.sanshiro.sealEx.action.EXTERNAL_DOWNLOAD").setPackage("com.sanshiro.sealex")
        bound = runCatching { bindService(intent, connection, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
        status = if (bound) "Connecting…" else "Service unavailable. Check installation and enable External Download Service in SealEx."
    }
    private fun start(input: String, confirmed: Boolean) {
        if (!confirmed || busy || !connected || destroyed) return
        val urls = input.lineSequence().map(String::trim).filter(String::isNotBlank).toList()
        if (urls.size !in 1..10) {
            status = "Enter one to ten authorized recording URLs, one per line."
            return
        }
        val parsed = urls.map { value ->
            runCatching { URI(value) }.getOrNull()?.takeIf {
                it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null &&
                    it.fragment == null && value.length <= 2048
            }?.toASCIIString()
        }
        if (parsed.any { it == null }) {
            status = "Every line must be a valid public HTTPS recording URL."
            return
        }
        if (checkSelfPermission(mediaPermission()) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(mediaPermission()); return
        }
        batch = parsed.filterNotNull()
        reports.clear()
        index = 0
        stopping = false
        busy = true
        sessionNumber++
        submitNext()
    }
    private fun submitNext() {
        if (stopping || index >= batch.size || !connected || destroyed) {
            busy = false
            status = "${reports.count { it.startsWith("PASS:") }} of ${batch.size} recordings passed. " +
                (if (stopping || !connected) "Batch stopped." else "Batch finished. No Yoto upload performed.")
            return
        }
        val service = remote ?: run { busy = false; status = "Service disconnected."; return }
        val generation = sessionNumber
        val url = batch[index]
        submitting = true
        early.clear()
        status = "Recording ${index + 1} of ${batch.size}: submitting…"
        worker.execute {
            val result = runCatching {
                service.requestDownloadWithConfig(url,
                    """{"extractAudio":true,"cookies":false,"proxy":false,"aria2c":false}""")
            }
            val id = result.getOrNull()?.takeIf { it.isNotBlank() }
            if (destroyed) { if (id != null) runCatching { service.cancelDownload(id) } }
            else runOnUiThread {
                if (!destroyed) {
                    if (generation != sessionNumber || remote !== service) {
                        if (id != null) worker.execute { runCatching { service.cancelDownload(id) } }
                    } else {
                        submitting = false
                        if (id == null) {
                            stopping = true
                            finishItem("FAIL: request failed or its outcome is unknown. Check SealEx before retrying.")
                        } else {
                            task = id
                            status = "Recording ${index + 1} of ${batch.size}: awaiting callback."
                            timeout = lifecycleScope.launch {
                                delay(300_000)
                                if (task == id) {
                                    stopping = true
                                    worker.execute { runCatching { service.cancelDownload(id) } }
                                    task = null
                                    finishItem("FAIL: no terminal callback within five minutes. Check SealEx before retrying.")
                                }
                            }
                            val events = early.toList(); early.clear()
                            events.forEach(::handle)
                            if (stopping && task == id) cancel()
                        }
                    }
                }
            }
        }
    }
    private fun finishItem(report: String) {
        timeout?.cancel()
        timeout = null
        task = null
        importing = false
        reports.add(report)
        index++
        submitNext()
    }
    private fun cancel() {
        stopping = true
        val id = task
        val service = remote
        if (id == null || service == null) {
            status = "Stopping after current operation…"
            return
        }
        status = "Requesting cancellation; remaining recordings will not start."
        worker.execute {
            val ok = runCatching { service.cancelDownload(id) }.isSuccess
            if (!ok) runOnUiThread { if (!destroyed && task == id) status = "Cancellation request failed. Check SealEx." }
        }
    }
    private class ProbeFailure(message: String) : Exception(message)

    @Suppress("DEPRECATION")
    private suspend fun prepareResult(json: String): String {
        val path = runCatching { JSONObject(json).optString("filePath") }.getOrNull()
        if (path.isNullOrBlank() || path == "null" || !path.startsWith("/")) throw ProbeFailure("Completion received, but no usable absolute file path was returned.")
        val root = Environment.getExternalStorageDirectory().canonicalFile
        val source = File(path).canonicalFile
        val allowed = listOf("Download", "Music", "Movies", "Podcasts", "Recordings").any {
            source.path.startsWith(File(root, it).canonicalPath + File.separator)
        }
        if (!allowed) throw ProbeFailure("Completion received, but the file is outside shared media folders. Set SealEx's output to a public Music or Download folder.")
        if (source.extension.lowercase() !in setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "m4b", "mp4", "webm")) throw ProbeFailure("Completion received, but the returned file is not a supported audio container.")
        if (!source.isFile || !source.canRead()) throw ProbeFailure("Completion received, but Android denied direct file access or the file is missing. Automatic handoff is not verified.")
        val limit = 128L * 1024 * 1024
        val size = source.length()
        if (size !in 1..limit) throw ProbeFailure("File is empty or exceeds the 128 MiB probe limit.")
        val folder = File(cacheDir, "sealex-probe-${UUID.randomUUID()}")
        check(folder.mkdir())
        try {
            val input = File(folder, "input.${source.extension}")
            val output = File(folder, "prepared.m4a")
            source.inputStream().use { copyBounded(it, input, limit, size) { _, _ -> } }
            val preparation = AndroidAudioPreparation(AudioCompatibilityPolicy { yotoPreparedAudioMime(it) != null }, NativeAacConverter())
            val prepared = preparation.prepare(input, output)
            val format = preparation.format(prepared)
            val mime = requireNotNull(yotoPreparedAudioMime(format))
            val duration = preparation.inspect(prepared).durationMs
            return "PASS: callback → automatic file copy → CardLAB audio preparation. ${prepared.length()} bytes; $mime; ${duration?.let { "${it / 1000} s" } ?: "duration unknown"}. No Yoto upload performed."
        } finally { folder.deleteRecursively() }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                var url by remember { mutableStateOf("") }
                var confirmed by remember { mutableStateOf(false) }
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("CardLAB acquisition probe", style = MaterialTheme.typography.headlineSmall)
                    Text("Test up to ten authorized recordings sequentially. No Yoto or Spotify login. Disable SealEx's external service after testing.")
                    Button(onClick = ::connect, enabled = !connected && !busy) { Text("Connect to SealEx") }
                    OutlinedTextField(url, { url = it; confirmed = false }, enabled = !busy,
                        label = { Text("Authorized recording URLs (one per line)") }, modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 8)
                    Row {
                        Checkbox(confirmed, { confirmed = it }, enabled = !busy)
                        Text("I have permission to download, convert and use every selected recording.")
                    }
                    Button(onClick = { start(url, confirmed) }, enabled = connected && confirmed && url.isNotBlank() && !busy) { Text("Run acquisition test") }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    OutlinedButton(onClick = ::cancel, enabled = busy && !stopping) { Text("Stop batch") }
                    Text(status, style = MaterialTheme.typography.bodyLarge)
                    reports.forEachIndexed { i, report ->
                        HorizontalDivider()
                        Text("Recording ${i + 1}", style = MaterialTheme.typography.titleMedium)
                        Text(report)
                    }
                }
            }
        }
    }
    override fun onDestroy() {
        destroyed = true
        val id = task
        val service = remote
        worker.execute {
            if (service != null) {
                if (id != null) runCatching { service.cancelDownload(id) }
                runCatching { service.unregisterCallback(callback) }
            }
        }
        worker.shutdown()
        if (bound) runCatching { unbindService(connection) }
        super.onDestroy()
    }
}
