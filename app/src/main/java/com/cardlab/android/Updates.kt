package com.cardlab.android

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

internal data class StableRelease(val version: String, val notes: String, val url: String, val size: Long) {
    companion object {
        const val MAX_APK = 200_000_000L
        const val REPOSITORY = "joshlwilson87/CardLAB"

        fun parse(json: JSONObject): StableRelease {
            check(!json.getBoolean("draft") && !json.getBoolean("prerelease"))
            val tag = json.getString("tag_name")
            val version = tag.removePrefix("v")
            check(tag == "v$version" && VersionOrder.valid(version))
            val assets = json.getJSONArray("assets")
            val apk = "CardLAB-$version.apk"
            val asset = (0 until assets.length()).map(assets::getJSONObject).single { it.getString("name") == apk }
            val url = "https://github.com/$REPOSITORY/releases/download/$tag/$apk"
            val size = asset.getLong("size")
            check(asset.getString("browser_download_url") == url && size in 1..MAX_APK)
            return StableRelease(version, (json.opt("body") as? String).orEmpty().take(8_000), url, size)
        }
    }
}

class Updates(private val app: CardLabApp) {
    private val prefs = app.getSharedPreferences("updates", 0)
    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).followSslRedirects(false).build()
    private val downloads = http.newBuilder().callTimeout(10, TimeUnit.MINUTES).build()
    private val pm = app.packageManager
    private val installed = pm.getPackageInfo(app.packageName, 0)
    val version = installed.versionName ?: "unknown"
    private val installedBuild = installed.longVersionCode
    private val dir = File(app.cacheDir, "updates")
    private val file = File(dir, "update.apk")
    private val partial = File(dir, "update-partial.apk")
    private val savedCheck = prefs.takeIf { it.getLong("checked_build", -1) == installedBuild }
    private var release by mutableStateOf(savedCheck?.getString("release", null)?.let {
        runCatching { StableRelease.parse(JSONObject(it)) }.getOrNull()
    }?.takeIf { VersionOrder.valid(version) && VersionOrder.compare(it.version, version) > 0 })
    var status by mutableStateOf(when {
        release != null -> "Update available"
        savedCheck?.getString("outcome", null) == "verified" && savedCheck.getLong("last_success", 0) > 0 ->
            "Verified up to date"
        savedCheck?.getString("outcome", null) == "error" -> "Unable to verify updates"
        else -> "Not yet verified"
    })
        private set
    var last by mutableStateOf(prefs.getLong("last_success", 0))
        private set
    private var prompt by mutableStateOf(release != null && savedCheck?.getString("seen_version", null) != release?.version)
    private var checking by mutableStateOf(false)
    private var downloadCall by mutableStateOf<Call?>(null)
    private var progress by mutableFloatStateOf(0f)
    private var ready by mutableStateOf(false)
    private var showReady by mutableStateOf(false)
    private var installing by mutableStateOf(false)
    private var failure by mutableStateOf<String?>(null)

    init {
        // The verified file belongs to the current process. After process death, download it again.
        partial.delete()
        file.delete()
    }

    fun check(manual: Boolean = false) {
        if (checking || downloadCall != null || installing) return
        val now = System.currentTimeMillis()
        if (!manual && prefs.getLong("checked_build", -1) == installedBuild &&
            now - prefs.getLong("last_attempt", 0) in 0 until TimeUnit.HOURS.toMillis(6)) return
        checking = true
        failure = null
        status = "Checking for updates…"
        app.scope.launch {
            val record = prefs.edit().putLong("checked_build", installedBuild).remove("release")
            try {
                val (json, found) = withContext(Dispatchers.IO) {
                    val request = Request.Builder()
                        .url("https://api.github.com/repos/${StableRelease.REPOSITORY}/releases/latest")
                        .header("Accept", "application/vnd.github+json")
                        .header("X-GitHub-Api-Version", "2022-11-28").build()
                    val json = http.newCall(request).execute().use { response ->
                        check(response.isSuccessful)
                        val body = requireNotNull(response.body)
                        val source = body.source()
                        check(!source.request(1_000_001))
                        JSONObject(source.readUtf8())
                    }
                    json to StableRelease.parse(json)
                }
                check(VersionOrder.valid(version))
                last = System.currentTimeMillis()
                record.putLong("last_success", last)
                if (VersionOrder.compare(found.version, version) > 0) {
                    val sameDownload = release?.version == found.version
                    if (!sameDownload) discard()
                    release = found
                    status = if (ready) "Update downloaded and verified" else "Update available"
                    prompt = !ready && (manual || prefs.getString("seen_version", null) != found.version)
                    val compact = JSONObject()
                        .put("draft", false).put("prerelease", false)
                        .put("tag_name", "v${found.version}").put("body", found.notes)
                        .put("assets", json.getJSONArray("assets"))
                    record.putString("release", compact.toString()).putString("outcome", "available")
                } else {
                    discard()
                    release = null
                    prompt = false
                    status = "Verified up to date"
                    record.putString("outcome", "verified")
                }
            } catch (_: Exception) {
                discard()
                release = null
                prompt = false
                status = "Unable to verify updates"
                record.putString("outcome", "error")
            } finally {
                record.putLong("last_attempt", System.currentTimeMillis()).apply()
                checking = false
            }
        }
    }

    private fun dismissPrompt() {
        prompt = false
        release?.let { prefs.edit().putString("seen_version", it.version).apply() }
    }

    private fun download() {
        val found = release ?: return
        if (checking || downloadCall != null || installing) return
        dismissPrompt()
        failure = null
        discard()
        val call = downloads.newCall(Request.Builder().url(found.url).build())
        downloadCall = call
        progress = 0f
        status = "Downloading update…"
        app.scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    check(dir.isDirectory || dir.mkdirs())
                    call.execute().use { response ->
                        check(response.isSuccessful)
                        val body = requireNotNull(response.body)
                        check(body.contentLength() == -1L || body.contentLength() == found.size)
                        body.byteStream().use { input ->
                            partial.outputStream().use { output ->
                                val buffer = ByteArray(64 * 1024)
                                var bytes = 0L
                                var shown = 0L
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count == -1) break
                                    bytes += count
                                    check(bytes <= found.size)
                                    output.write(buffer, 0, count)
                                    if (bytes - shown >= 256 * 1024 || bytes == found.size) {
                                        shown = bytes
                                        withContext(Dispatchers.Main) { progress = bytes.toFloat() / found.size }
                                    }
                                }
                                check(bytes == found.size)
                            }
                        }
                    }
                    verify(partial, found)
                    check(!call.isCanceled() && partial.renameTo(file))
                }
                if (call.isCanceled()) {
                    discard()
                    status = "Download cancelled"
                } else {
                    ready = true
                    showReady = true
                    status = "Update downloaded and verified"
                }
            } catch (error: Exception) {
                discard()
                status = when {
                    call.isCanceled() -> "Download cancelled"
                    error is InvalidApk -> error.message.orEmpty()
                    else -> "Download interrupted. Check your connection and try again."
                }
                if (!call.isCanceled()) failure = status
            } finally {
                downloadCall = null
            }
        }
    }

    private class InvalidApk(message: String) : Exception(message)

    private fun verify(apk: File, found: StableRelease) {
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val candidate = pm.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: throw InvalidApk("Android could not verify the APK.")
        val current = pm.getPackageInfo(app.packageName, flags)
        if (candidate.packageName != current.packageName || candidate.longVersionCode <= current.longVersionCode ||
            candidate.versionName != found.version || (candidate.applicationInfo?.minSdkVersion ?: Int.MAX_VALUE) > Build.VERSION.SDK_INT
        ) throw InvalidApk("The APK package or version is incompatible with this installation.")
        val currentSigners = current.signingInfo?.apkContentsSigners.orEmpty().toSet()
        val newSigners = candidate.signingInfo?.apkContentsSigners.orEmpty().toSet()
        if (currentSigners.isEmpty() || currentSigners != newSigners) {
            throw InvalidApk("The APK signing certificate does not match CardLAB.")
        }
    }

    private fun install(openSettings: (Intent) -> Unit, openInstaller: (Intent) -> Unit) {
        if (!ready || installing) return
        if (!file.isFile) {
            discard()
            status = "Android cleared the downloaded APK. Download it again."
            return
        }
        showReady = false
        try {
            if (!pm.canRequestPackageInstalls()) {
                status = "Allow CardLAB to install apps in Android Settings, then tap Install update."
                openSettings(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")))
                showReady = true
                return
            }
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", file)
            @Suppress("DEPRECATION") // The package installer returns an explicit user-mediated install result.
            val intent = Intent(Intent.ACTION_INSTALL_PACKAGE, uri)
                .putExtra(Intent.EXTRA_RETURN_RESULT, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            installing = true
            status = "Confirm installation in Android"
            openInstaller(intent)
        } catch (_: Exception) {
            installing = false
            status = "Unable to open Android installer"
            failure = status
        }
    }

    fun installationFinished(result: Int) {
        installing = false
        discard()
        status = when (result) {
            android.app.Activity.RESULT_OK -> "Android completed the installation."
            android.app.Activity.RESULT_CANCELED -> "Installation cancelled."
            else -> "Android could not install the update."
        }
        if (result != android.app.Activity.RESULT_OK && result != android.app.Activity.RESULT_CANCELED) failure = status
    }

    private fun discard() {
        if (file.isFile) {
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", file)
            app.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        file.delete()
        partial.delete()
        ready = false
        showReady = false
    }

    @Composable
    fun SettingsPanel(openSettings: (Intent) -> Unit, openInstaller: (Intent) -> Unit) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("CardLAB · Version $version", style = MaterialTheme.typography.titleMedium)
                Text(status)
                Text(
                    if (last == 0L) "No successful check yet"
                    else "Last verified ${DateFormat.getDateTimeInstance().format(Date(last))}",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(onClick = { check(true) }, enabled = !checking && downloadCall == null && !installing) {
                    Text("Check for updates")
                }
                if (release != null && !ready && !checking && downloadCall == null && !installing) {
                    TextButton(onClick = { prompt = true }) { Text("View update") }
                }
                if (ready && !installing) {
                    TextButton(onClick = { install(openSettings, openInstaller) }) { Text("Install update") }
                    TextButton(onClick = { discard(); status = "Update available" }) { Text("Discard download") }
                }
            }
        }
    }

    @Composable
    fun Prompt(allowed: Boolean, openSettings: (Intent) -> Unit, openInstaller: (Intent) -> Unit) {
        if (!allowed) return
        val found = release
        val error = failure
        when {
            error != null -> AlertDialog(
                onDismissRequest = { failure = null },
                title = { Text("Update could not finish") },
                text = { Text(error) },
                confirmButton = { TextButton(onClick = { failure = null }) { Text("Done") } }
            )
            downloadCall != null -> AlertDialog(
                onDismissRequest = { },
                title = { Text("Downloading update") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        Text("${(progress * 100).toInt()}%")
                    }
                },
                confirmButton = { TextButton(onClick = { downloadCall?.cancel() }) { Text("Cancel download") } }
            )
            ready && showReady -> AlertDialog(
                onDismissRequest = { showReady = false },
                title = { Text("Update ready to install") },
                text = { Text(status) },
                confirmButton = { TextButton(onClick = { install(openSettings, openInstaller) }) { Text("Install update") } },
                dismissButton = { TextButton(onClick = { showReady = false }) { Text("Later") } }
            )
            prompt && found != null -> AlertDialog(
                onDismissRequest = ::dismissPrompt,
                title = { Text("Update available · ${found.version}") },
                text = {
                    Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                        Text("Version $version → ${found.version}")
                        Text(found.notes.ifBlank { "No release notes provided." })
                    }
                },
                confirmButton = { TextButton(onClick = ::download) { Text("Update now") } },
                dismissButton = { TextButton(onClick = ::dismissPrompt) { Text("Later") } }
            )
        }
    }
}
