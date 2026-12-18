package com.cardlab.android

import com.cardlab.android.tutorial.*
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import androidx.compose.ui.text.input.PasswordVisualTransformation

@Composable
fun ProductionPlaylistScreen(
    app: CardLabApp,
    model: PlaylistIntegrationModel,
    jobsOnly: Boolean,
    podcastsOnly: Boolean = false,
    onOpenJobs: () -> Unit,
    onSettings: () -> Unit,
    onAuthorize: () -> Unit,
    signInError: String? = null,
    onExit: () -> Unit,
    onWriteCard: (String) -> Unit,
    onDesignCard: (String) -> Unit,
    sharedPodcast: String? = null,
    creationSource: String? = null,
    reviewGuideAttempt: String? = null,
    podcastGuideAttempt: String? = null,
    onCreationSourceHandled: () -> Unit = {}
) {
    val account by app.yoto.processingAccount.collectAsState()
    val owner = model.active?.takeIf { it.account == account }
    val connected by app.yoto.connected.collectAsState()
    val loginGeneration by app.yoto.loginChanges.collectAsState()
    var preparing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(connected, loginGeneration, retry) {
        if (!connected || (account != null && retry == 0)) return@LaunchedEffect
        preparing = true
        error = null
        try { app.preparePlaylistProcessing() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            error = when (failure) {
                is YotoAccessException -> failure.message
                is java.io.IOException -> "Could not reach Yoto to verify API access. Check your connection."
                else -> "Could not verify Yoto management access. Reconnect or try again."
            }
        } finally { preparing = false }
    }
    val guide = LocalGuideRuntime.current
    val guideProgress = guide?.progress
    LaunchedEffect(owner, preparing, guideProgress) {
        val ownsGuide = !jobsOnly && (if (podcastsOnly)
            guide?.ownsAttempt(PodcastGuide.ID, podcastGuideAttempt) == true
            else guide?.ownsAttempt(SpotifyGuide.ID, reviewGuideAttempt) == true)
        if (owner != null && !preparing && ownsGuide && guideProgress?.stepId == "yoto") {
            guide?.ticket()?.let { guide.accept(it, "yoto.ready") }
        }
    }
    if (owner == null || preparing) {
        BackHandler(onBack = onExit)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HubHeader(when { jobsOnly -> "Playlist jobs"; podcastsOnly -> "Podcasts"; else -> "Create a playlist" }, onExit, onSettings)
            if (podcastsOnly) YotoPodcastHandoff()
            Text("Connect Yoto with permission to create personal playlists.")
            (signInError ?: error)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (preparing) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(onClick = onAuthorize, enabled = !preparing, modifier = Modifier.guideTarget(SpotifyGuide.YOTO)) { Text("Authorize Yoto") }
            if (connected) OutlinedButton(onClick = { retry++ }, enabled = !preparing) { Text("Verify access") }
        }
    } else key(account) {
        if (jobsOnly) {
            BackHandler(onBack = onExit)
            val jobError by app.playlistProcessing.jobs.error.collectAsState()
            Column(Modifier.fillMaxSize()) {
                jobError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                PlaylistJobsScreen(app.playlistProcessing.jobs, onExit, onWriteCard, onDesignCard,
                    Modifier.weight(1f), onSettings = onSettings, activeReferences = {
                        owner.activeReviewReferences()
                    })
            }
        } else if (podcastsOnly) {
            val spotifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                owner.spotify.authorizationResult(it.data)
            }
            DisposableEffect(owner, spotifyLauncher) {
                owner.launchSpotify = { spotifyLauncher.launch(it) }
                onDispose { owner.launchSpotify = null }
            }
            PodcastsScreen(app, owner.account, onExit, onOpenJobs, onSettings, owner.spotify, sharedPodcast, podcastGuideAttempt)
        } else {
            // Scope the review before composing it, so no old Spotify selection
            // or normal draft can be observed by the new attempt for a frame.
            LaunchedEffect(owner, reviewGuideAttempt) { owner.selectReviewAttempt(reviewGuideAttempt) }
            if (owner.reviewAttemptId == reviewGuideAttempt) {
                key(reviewGuideAttempt) {
                    ConnectedPlaylistScreen(app, owner, onExit, onOpenJobs, onSettings,
                        creationSource, reviewGuideAttempt, onCreationSourceHandled)
                }
            } else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ConnectedPlaylistScreen(
    app: CardLabApp,
    owner: PlaylistAccountSession,
    onExit: () -> Unit,
    onOpenJobs: () -> Unit,
    onSettings: () -> Unit,
    creationSource: String?,
    reviewGuideAttempt: String?,
    onCreationSourceHandled: () -> Unit
) {
    val session = owner.currentReview
    val spotify = owner.spotify
    val spotifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        spotify.authorizationResult(it.data)
    }
    DisposableEffect(owner, spotifyLauncher) {
        owner.launchSpotify = { spotifyLauncher.launch(it) }
        onDispose { owner.launchSpotify = null }
    }
    val audioLocation = remember(app) { AudioImportLocation(app) }
    val folder = remember(app, owner.account) { AudioImportFolder(app, owner.account) }
    var folderUri by remember(folder) { mutableStateOf(folder.selected()) }
    var folderNotice by remember { mutableStateOf<String?>(null) }
    val scanningFolder = owner.refreshingFolder
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try { folder.select(uri); folderUri = uri; folderNotice = null }
            catch (_: Exception) { folderNotice = "Could not retain access to this folder." }
        }
    }
    LaunchedEffect(owner, folderUri, session) { owner.scheduleFolderRefresh(session) }
    val catalogPicker = rememberLauncherForActivityResult(RememberedAudioDocuments(audioLocation)) {
        audioLocation.remember(it.firstOrNull())
        owner.addRecordings(it, create = false, session = session)
    }
    val externalCatalogPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let(owner::importPermittedCatalog)
    }
    var discoveryOptions by remember { mutableStateOf(false) }
    var catalogConfirmation by remember { mutableStateOf(false) }
    val playlistPicker = rememberLauncherForActivityResult(RememberedAudioDocuments(audioLocation)) {
        audioLocation.remember(it.firstOrNull())
        owner.addRecordings(it, create = true, session = session)
    }
    var coverError by remember { mutableStateOf<String?>(null) }
    val chooseCover = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && session.review != null) {
            coverError = if (runCatching { AudioPicker.retain(app, uri) }.isSuccess) {
                session.artwork = uri.toString()
                null
            } else "The selected cover could not be opened with persistent access."
        }
    }
    var addPermitted by remember { mutableStateOf(false) }
    val pending by spotify.pendingImport.collectAsState()
    val jobError by app.playlistProcessing.jobs.error.collectAsState()
    val sourceControls: @Composable (() -> Unit) -> Unit = { onOpenSeal ->
        if (session.page == "review") {
            var sourceOptions by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val enabled = !owner.importing && !session.busy && !scanningFolder
                Button(enabled = enabled, modifier = Modifier.weight(1f).guideTarget(SpotifyGuide.AUDIO), onClick = {
                    if (folderUri == null) catalogPicker.launch(arrayOf("audio/*"))
                    else { folderNotice = null; owner.refreshFolder(folder, explicit = true, session = session) }
                }) {
                    Text(when {
                        scanningFolder -> "Scanning…"
                        folderUri != null -> "Refresh audio"
                        else -> "Import audio"
                    })
                }
                if (session.review != null) {
                    OutlinedButton(onClick = onOpenSeal, enabled = enabled,
                        contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Open Seal") }
                } else if (folderUri != null) {
                    OutlinedButton(onClick = { catalogPicker.launch(arrayOf("audio/*")) }, enabled = enabled) { Text("Files") }
                }
                Box {
                    OutlinedButton(onClick = { sourceOptions = true }, enabled = enabled) { Text("More") }
                    DropdownMenu(expanded = sourceOptions, onDismissRequest = { sourceOptions = false }) {
                        if (session.review != null && folderUri != null) {
                            DropdownMenuItem(text = { Text("Choose audio files instead") }, onClick = {
                                sourceOptions = false
                                catalogPicker.launch(arrayOf("audio/*"))
                            })
                        }
                        if (session.review == null) {
                            DropdownMenuItem(text = { Text("Add files to recording library") }, onClick = {
                                sourceOptions = false
                                catalogPicker.launch(arrayOf("audio/*"))
                            })
                        }
                        DropdownMenuItem(text = { Text("Audio folder settings") }, onClick = {
                            sourceOptions = false; onSettings()
                        })
                        DropdownMenuItem(text = { Text("Add a permitted audio link") }, onClick = {
                            sourceOptions = false; addPermitted = true
                        })
                        DropdownMenuItem(text = { Text("Discovery sources") }, onClick = {
                            sourceOptions = false; discoveryOptions = true
                        })
                        DropdownMenuItem(text = { Text("Import permitted catalog") }, onClick = {
                            sourceOptions = false; catalogConfirmation = true
                        })
                        if (session.review != null) {
                            DropdownMenuItem(text = { Text(if (session.artwork == null) "Choose cover artwork" else "Replace cover") }, onClick = {
                                sourceOptions = false; chooseCover.launch(arrayOf("image/png", "image/jpeg"))
                            })
                            if (session.artwork != null) {
                                DropdownMenuItem(text = { Text("Remove cover") }, onClick = {
                                    sourceOptions = false
                                    session.artwork = null
                                })
                            }
                        }
                        Text("Spotify imports metadata only. Use permitted audio.", modifier = Modifier.widthIn(max = 240.dp).padding(12.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            (folderNotice ?: owner.folderStatus)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            coverError?.let { Text(it, color = MaterialTheme.colorScheme.error, maxLines = 2) }
            owner.notice?.let { Text(it, maxLines = 2) }
        }
    }
    Column(Modifier.fillMaxSize()) {
        jobError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (owner.importing) LinearProgressIndicator(Modifier.fillMaxWidth())
        PlaylistFlowScreen(owner.workflow, spotify, session, onExit, onOpenJobs, Modifier.weight(1f),
            draftAccount = owner.account, draftGuideAttempt = reviewGuideAttempt, onSettings = onSettings,
            creationSource = creationSource.takeUnless { it == "audio" && (owner.importing || scanningFolder) },
            onCreationSourceHandled = onCreationSourceHandled,
            onStartAudio = { playlistPicker.launch(arrayOf("audio/*")) },
            sourceControls = sourceControls,
            folderControls = FolderRecordingControls(folderUri != null, scanningFolder, owner.folderStatus,
                { folderPicker.launch(folderUri) }, { explicit -> owner.refreshFolder(folder, explicit, session) }))
    }
    if (discoveryOptions) AlertDialog(onDismissRequest = { discoveryOptions = false },
        title = { Text("Recording discovery sources") },
        text = {
            Column {
                Text("Your local recordings are always searched. Enabled providers receive song title searches only.")
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(owner.commonsEnabled, { owner.setDiscoverySources(it, owner.archiveEnabled, owner.catalogEnabled) })
                    Text("Wikimedia Commons")
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(owner.archiveEnabled, { owner.setDiscoverySources(owner.commonsEnabled, it, owner.catalogEnabled) })
                    Text("Internet Archive")
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(owner.catalogEnabled, { owner.setDiscoverySources(owner.commonsEnabled, owner.archiveEnabled, it) })
                    Text("My permitted catalog")
                }
            }
        }, confirmButton = { TextButton(onClick = { discoveryOptions = false }) { Text("Done") } })
    if (catalogConfirmation) AlertDialog(onDismissRequest = { catalogConfirmation = false },
        title = { Text("Import recordings you can reuse?") },
        text = { Text("Choose a JSON recording catalog only if you have permission to download and use its audio. CardLAB stores the catalog privately for this account.") },
        confirmButton = { TextButton(onClick = {
            catalogConfirmation = false
            externalCatalogPicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        }) { Text("Choose permitted catalog") } },
        dismissButton = { TextButton(onClick = { catalogConfirmation = false }) { Text("Cancel") } })
    if (addPermitted) {
        var title by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        val parsed = url.trim().toHttpUrlOrNull()?.takeIf(::publicDownloadUrl)
        var companion by remember { mutableStateOf(false) }
        val configured = configuredCompanionSigners().isNotEmpty()
        val eligible = parsed?.let(::companionSourceFor) != null
        AlertDialog(onDismissRequest = { addPermitted = false }, title = { Text("Add permitted audio") },
            text = { Column {
                OutlinedTextField(title, { title = it.take(250) }, label = { Text("Recording title") }, singleLine = true)
                OutlinedTextField(url, { url = it.take(4_096) }, label = { Text("HTTPS audio file URL") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation())
                if (configured) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(companion, { companion = it })
                        Text("Use CardLAB Audio Engine (trial)")
                    }
                    if (companion && !eligible) Text("Choose a supported direct audio file URL without credentials or query parameters (such as MP3, M4A, OGG, WAV or FLAC). Webpages are not supported.")
                    if (companion && eligible) Text("Requires the trusted Audio Engine. No automatic fallback. Only use files you are authorised to download and copy into Yoto.")
                }
                Text("Confirm you have permission to download and use this recording in Yoto.")
            } }, dismissButton = { TextButton(onClick = { addPermitted = false }) { Text("Cancel") } },
            confirmButton = { TextButton(enabled = title.isNotBlank() && parsed != null && (!companion || (configured && eligible)), onClick = {
                addPermitted = false
                owner.addPermittedRecording(title.trim(), requireNotNull(parsed).toString(), session.review == null, companion, session)
            }) { Text("Approve link") } })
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


@Composable
internal fun AudioFolderSettings(owner: PlaylistAccountSession) {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val folder = remember(context, owner.account) { AudioImportFolder(context, owner.account) }
    var folderUri by remember(folder) { mutableStateOf(folder.selected()) }
    var folderNotice by remember(folder) { mutableStateOf<String?>(null) }
    var cleanupEnabled by remember(folder) { mutableStateOf(folder.cleanupEnabled()) }
    var confirmAutomaticCleanup by remember { mutableStateOf(false) }
    var requestCleanupAccess by remember { mutableStateOf(false) }
    val cleanupFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                folder.enableCleanup(uri)
                cleanupEnabled = true
                folderNotice = "Cleanup access enabled for the selected folder."
            } catch (_: Exception) { folderNotice = "Select the same saved folder and allow access to enable cleanup." }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try { folder.select(uri); folderUri = uri; cleanupEnabled = folder.cleanupEnabled(); folderNotice = null }
            catch (_: Exception) { folderNotice = "Could not retain access to this folder." }
        }
    }
    Text("Audio download folder", style = MaterialTheme.typography.titleLarge)
    Text(if (folderUri == null) "No folder selected" else "Download folder configured")
    OutlinedButton(onClick = { picker.launch(folderUri) }) { Text(if (folderUri == null) "Choose folder" else "Change folder") }
    if (folderUri != null) {
        OutlinedButton(onClick = {
            if (cleanupEnabled) {
                try { folder.disableCleanup(); cleanupEnabled = false; folderNotice = "Cleanup access disabled." }
                catch (_: Exception) { folderNotice = "Could not revoke cleanup access." }
            } else requestCleanupAccess = true
        }) { Text(if (cleanupEnabled) "Disable cleanup access" else "Enable cleanup access") }
        if (cleanupEnabled) OutlinedButton(onClick = {
            if (folder.automaticCleanup()) {
                try { folder.setAutomaticCleanup(false); folderNotice = "Automatic cleanup disabled." }
                catch (_: Exception) { folderNotice = "Could not disable automatic cleanup." }
            } else confirmAutomaticCleanup = true
        }) { Text(if (folder.automaticCleanup()) "Disable automatic cleanup" else "Enable automatic cleanup") }
        TextButton(onClick = {
            try { folder.forget(); folderUri = null; cleanupEnabled = false; folderNotice = "Folder forgotten." }
            catch (_: Exception) { folderNotice = "Could not forget the folder." }
        }) { Text("Forget folder") }
    }
    folderNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    if (confirmAutomaticCleanup) AlertDialog(onDismissRequest = { confirmAutomaticCleanup = false },
        title = { Text("Automatically delete uploaded audio?") },
        text = { Text("After a verified playlist finishes while viewing its progress, eligible original audio and matching thumbnails in this download folder will be permanently deleted without another confirmation. Files needed by other drafts or jobs are retained.") },
        confirmButton = { TextButton(onClick = {
            confirmAutomaticCleanup = false
            try { folder.setAutomaticCleanup(true); folderNotice = "Automatic cleanup enabled." }
            catch (_: Exception) { folderNotice = "Could not enable automatic cleanup." }
        }) { Text("Enable") } },
        dismissButton = { TextButton(onClick = { confirmAutomaticCleanup = false }) { Text("Cancel") } })
    if (requestCleanupAccess) AlertDialog(onDismissRequest = { requestCleanupAccess = false },
        title = { Text("Allow source audio cleanup?") },
        text = { Text("Select the same download folder to grant write access. CardLAB only deletes individually confirmed source files from verified jobs. You can disable cleanup access later.") },
        confirmButton = { TextButton(onClick = { requestCleanupAccess = false; cleanupFolderPicker.launch(folderUri) }) { Text("Choose folder") } },
        dismissButton = { TextButton(onClick = { requestCleanupAccess = false }) { Text("Cancel") } })
}
