package com.cardlab.android

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ProductionPlaylistScreen(
    app: CardLabApp,
    onAuthorize: () -> Unit,
    onExit: () -> Unit,
    onWriteCard: (String) -> Unit,
    onDesignCard: (String) -> Unit
) {
    val account by app.yoto.processingAccount.collectAsState()
    val connected by app.yoto.connected.collectAsState()
    val scope = rememberCoroutineScope()
    var preparing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun prepare() {
        if (preparing) return
        preparing = true
        error = null
        scope.launch {
            try { app.preparePlaylistProcessing() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Could not verify Yoto management access. Reconnect or try again." }
            finally { preparing = false }
        }
    }
    LaunchedEffect(connected) { if (connected && account == null) prepare() }
    if (account == null || preparing) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onExit) { Text("Back to CardLAB") }
            Text("Create a playlist", style = MaterialTheme.typography.headlineMedium)
            Text("Connect Yoto with permission to create personal playlists.")
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (preparing) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(onClick = onAuthorize, enabled = !preparing) { Text("Authorize Yoto") }
            if (connected) OutlinedButton(onClick = { prepare() }, enabled = !preparing) { Text("Verify access") }
        }
    } else key(account) {
        ConnectedPlaylistScreen(app, onExit, onWriteCard, onDesignCard)
    }
}

@Composable
private fun ConnectedPlaylistScreen(
    app: CardLabApp,
    onExit: () -> Unit,
    onWriteCard: (String) -> Unit,
    onDesignCard: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember { PlaylistReviewSession() }
    var candidates by remember { mutableStateOf(emptyList<AudioCandidate>()) }
    var importing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var spotifyResult by remember { mutableStateOf<((Intent?) -> Unit)?>(null) }
    val spotifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        spotifyResult?.invoke(it.data)
    }
    val spotify = remember {
        SpotifyBrowserAdapter(SpotifyImportService(app), scope) { spotifyLauncher.launch(it) }
    }
    DisposableEffect(spotify) {
        spotifyResult = spotify::authorizationResult
        onDispose { spotify.close() }
    }
    val workflow = remember {
        PlaylistWorkflowAdapter(
            { PlaylistDiscovery(listOf(DiscoveryProvider("Local audio", LocalAudioDiscovery(candidates)))) },
            AudioPreview(app), app.playlistProcessing.submission::submit
        )
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            importing = true
            scope.launch {
                try {
                    val retained = withContext(Dispatchers.IO) {
                        uris.filter { runCatching { AudioPicker.retain(context, it) }.isSuccess }
                    }
                    val result = LocalAudioCatalog(app).inspect(retained)
                    candidates = (candidates + result.candidates).distinctBy { it.reference }
                    notice = "${candidates.size} local recordings available. ${uris.size - result.candidates.size} could not be added."
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { notice = "Could not inspect selected audio." }
                finally { importing = false }
            }
        }
    }
    val pending by spotify.pendingImport.collectAsState()
    val jobError by app.playlistProcessing.jobs.error.collectAsState()
    Column(Modifier.fillMaxSize()) {
        Text("Spotify imports metadata only. Select audio you are permitted to use.")
        OutlinedButton(onClick = { picker.launch(arrayOf("audio/*")) },
            enabled = !importing && !session.busy && session.review == null) { Text("Add local recordings") }
        notice?.let { Text(it) }
        jobError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (importing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!importing) PlaylistFlowScreen(workflow, spotify, app.playlistProcessing.jobs, session,
            onExit, onWriteCard, onDesignCard, Modifier.weight(1f))
    }
    pending?.let { imported ->
        val missing = imported.rows.filter { it.track == null }
        AlertDialog(onDismissRequest = spotify::rejectImport,
            title = { Text("Import from Spotify") },
            text = { Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                Text("${imported.rows.size - missing.size} available tracks; ${missing.size} unavailable.")
                missing.forEach { Text("Track ${it.position + 1}: ${it.unavailableReason ?: "Unavailable"}") }
                Text("Unavailable tracks will be excluded. Audio and artwork are not transferred from Spotify.")
            } },
            confirmButton = { TextButton(onClick = spotify::acceptImport) { Text("Import available tracks") } },
            dismissButton = { TextButton(onClick = spotify::rejectImport) { Text("Cancel") } })
    }
}
