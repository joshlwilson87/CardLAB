package com.cardlab.android

import com.cardlab.android.tutorial.SpotifyGuide
import com.cardlab.android.tutorial.guideTarget

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun HubHeader(title: String, onBack: (() -> Unit)? = null, onSettings: (() -> Unit)? = null, showTitle: Boolean = true) {
    if (!showTitle && onBack == null && onSettings == null) return
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = "Back" }) {
            Text("←", style = MaterialTheme.typography.titleLarge)
        }
        if (showTitle) Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        else Spacer(Modifier.weight(1f))
        if (onSettings != null) TextButton(onClick = onSettings) { Text("Settings") }
    }
}

@Composable
internal fun HomeHeader(onGuides: (() -> Unit)?, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BrandHeader(Modifier.weight(1f))
        if (onGuides != null) TextButton(onClick = onGuides) { Text("Guides") }
        IconButton(onClick = onSettings) {
            Icon(painterResource(R.drawable.ic_settings), contentDescription = "Settings")
        }
    }
}

@Composable
internal fun AppTabs(current: AppPage, onSelect: (AppPage) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        AppPage.destinations.forEach { page ->
            NavigationBarItem(selected = current == page, onClick = { if (current != page) onSelect(page) },
                icon = { DestinationIcon(page) }, label = { Text(page.title, maxLines = 1, overflow = TextOverflow.Ellipsis) })
        }
    }
}

@Composable
private fun DestinationIcon(page: AppPage) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(24.dp).clearAndSetSemantics {}) {
        val unit = size.minDimension / 24f
        val width = 1.8f * unit
        val outline = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun path(vararg coordinates: Pair<Int, Int>) {
            val outlinePath = Path().apply {
                coordinates.forEachIndexed { index, (x, y) ->
                    if (index == 0) moveTo(x * unit, y * unit) else lineTo(x * unit, y * unit)
                }
            }
            drawPath(outlinePath, color, style = outline)
        }
        when (page) {
            AppPage.Home -> {
                path(2 to 11, 12 to 3, 22 to 11)
                path(5 to 10, 5 to 21, 10 to 21, 10 to 15, 14 to 15, 14 to 21, 19 to 21, 19 to 10)
            }
            AppPage.Library -> {
                drawRoundRect(color, Offset(4 * unit, 4 * unit), Size(16 * unit, 16 * unit), CornerRadius(2 * unit), style = outline)
                path(8 to 8, 16 to 8)
                path(8 to 12, 16 to 12)
                path(8 to 16, 13 to 16)
            }
            AppPage.CreateHub -> {
                drawCircle(color, 9 * unit, style = outline)
                path(8 to 12, 16 to 12)
                path(12 to 8, 12 to 16)
            }
            AppPage.Cards -> {
                drawRoundRect(color, Offset(3 * unit, 6 * unit), Size(18 * unit, 13 * unit), CornerRadius(3 * unit), style = outline)
                path(7 to 11, 11 to 11)
                path(7 to 15, 16 to 15)
            }
            AppPage.Studio -> {
                path(4 to 16, 4 to 20, 8 to 20, 20 to 8, 16 to 4, 4 to 16)
                path(13 to 7, 17 to 11)
            }
            else -> Unit
        }
    }
}

@Composable
private fun HubContent(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
internal fun HomeHub(draftTitle: String?, jobs: List<PlaylistJobUi>, recent: List<Playlist>,
    onCreate: () -> Unit, onWrite: () -> Unit, onStudio: () -> Unit,
    onJobs: () -> Unit, onPodcasts: () -> Unit, onResume: () -> Unit, onOpen: (Playlist) -> Unit
) = HubContent {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionTile("Make a music playlist", "Choose your music", Sky, onCreate, Modifier.weight(1f).fillMaxHeight().guideTarget(SpotifyGuide.START), compact = true)
        ActionTile("Podcasts", "Find a show", Mint, onPodcasts, Modifier.weight(1f).fillMaxHeight(), compact = true)
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionTile("Write a card", "Choose from Library", Butter, onWrite, Modifier.weight(1f).fillMaxHeight(), compact = true)
        ActionTile("Design a label", "Open Studio", Lavender, onStudio, Modifier.weight(1f).fillMaxHeight(), compact = true)
    }
    val unfinished = jobs.filter { it.canRetry || it.canCancel || it.canReconcile }
    if (draftTitle != null || unfinished.isNotEmpty()) {
        Text("Continue", style = MaterialTheme.typography.titleLarge)
        if (draftTitle != null) ActionTile("Resume playlist", draftTitle, Sky, onResume, Modifier.fillMaxWidth(), compact = true)
        if (unfinished.isNotEmpty()) {
            val description = if (unfinished.size == 1) unfinished.first().title else "${unfinished.size} playlists in progress"
            ActionTile("Check playlist progress", description, Lavender, onJobs, Modifier.fillMaxWidth(), compact = true)
        }
    }
    if (recent.isNotEmpty()) {
        Text("Recent in your library", style = MaterialTheme.typography.titleLarge)
        recent.forEach { item -> PlaylistRow(item) { onOpen(item) } }
    }
}

@Composable
internal fun CreateHubContent(draftTitle: String?, jobs: List<PlaylistJobUi>,
    onSpotify: () -> Unit, onAudio: () -> Unit, onPlaylist: () -> Unit, onPodcasts: () -> Unit, onJobs: () -> Unit
) = HubContent {
    ActionTile("Spotify playlists", "Choose a playlist to import", Mint, onSpotify, Modifier.fillMaxWidth().guideTarget(SpotifyGuide.START), compact = true)
    ActionTile("Podcasts", "Find a show or add an RSS feed", Sky, onPodcasts, Modifier.fillMaxWidth(), compact = true)
    ActionTile("Local audio", "Choose files from your phone", Butter, onAudio, Modifier.fillMaxWidth(), compact = true)
    if (draftTitle != null) {
        ActionTile("Resume playlist", draftTitle, Lavender, onPlaylist, Modifier.fillMaxWidth(), compact = true)
    } else OutlinedButton(onClick = onPlaylist, modifier = Modifier.fillMaxWidth()) { Text("Other playlist sources") }
    OutlinedButton(onClick = onJobs, modifier = Modifier.fillMaxWidth()) {
        Text(if (jobs.isEmpty()) "Playlist jobs" else "Playlist jobs (${jobs.size})")
    }
}

@Composable
internal fun CardsHub(onWrite: () -> Unit, onRead: () -> Unit, onManage: () -> Unit, onReset: () -> Unit) = HubContent {
    ActionTile("Write a card", "Choose from Library", Butter, onWrite, Modifier.fillMaxWidth())
    ActionTile("Read a card", "See what’s on a card", Mint, onRead, Modifier.fillMaxWidth(), compact = true)
    OutlinedButton(onClick = onReset, modifier = Modifier.fillMaxWidth()) { Text("Reset reusable card") }
    OutlinedButton(onClick = onManage, modifier = Modifier.fillMaxWidth()) { Text("More card tools") }
}

@Composable
internal fun CreationStage(step: Int) {
    val label = when (step) { 1 -> "Choose audio"; 2 -> "Review tracks"; else -> "Processing" }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Step $step of 3 · $label", style = MaterialTheme.typography.labelMedium)
        LinearProgressIndicator(progress = { step / 3f }, modifier = Modifier.fillMaxWidth().clearAndSetSemantics {})
    }
}

@Composable
internal fun PlaylistDetailContent(playlist: Playlist, chapters: List<String>, history: List<WriteEntry>,
    designs: List<StudioDesign>, cardActions: PlaylistCardActions, canEdit: Boolean,
    onLibraryAction: (LibraryAction) -> Unit, onNewDesign: () -> Unit,
    onDesign: (StudioDesign) -> Unit, onDirect: () -> Unit, onDonor: () -> Unit,
    onHistory: () -> Unit
) = HubContent {
    var more by rememberSaveable(playlist.id) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { PlaylistRow(playlist) }
        Box {
            OverflowButton("Playlist options") { more = true }
            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                if (cardActions.canUseDonor) DropdownMenuItem(text = { Text("Write using a linked card") },
                    onClick = { more = false; onDonor() })
                if (canEdit) listOf(LibraryAction.RENAME, LibraryAction.ARTWORK, LibraryAction.DELETE).forEach { action ->
                    DropdownMenuItem(text = { Text(action.label) }, onClick = { more = false; onLibraryAction(action) })
                }
                val writes = verifiedPlaylistWrites(history, playlist.id)
                DropdownMenuItem(text = { Text(if (writes.isEmpty()) "Write history" else "Write history (${writes.size})") },
                    onClick = { more = false; onHistory() })
            }
        }
    }
    if (cardActions.directPayload != null) {
        Button(onClick = onDirect, modifier = Modifier.fillMaxWidth().guideTarget(SpotifyGuide.WRITE)) { Text("Write to card") }
    } else if (cardActions.canUseDonor) {
        Button(onClick = onDonor, modifier = Modifier.fillMaxWidth().guideTarget(SpotifyGuide.WRITE)) { Text("Write using a linked card") }
    }

    OutlinedButton(onClick = onNewDesign, modifier = Modifier.fillMaxWidth()) { Text("Design a label") }
    designs.forEach { design ->
        OutlinedButton(onClick = { onDesign(design) }, modifier = Modifier.fillMaxWidth()) { Text(design.title) }
    }
    HorizontalDivider()
    var expanded by rememberSaveable(playlist.id) { mutableStateOf(false) }
    if (chapters.isEmpty()) Text("Chapter details are unavailable.", style = MaterialTheme.typography.bodyMedium)
    else {
        OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Text(if (expanded) "Hide tracks" else "Show ${chapters.size} tracks")
        }
        if (expanded) chapters.forEachIndexed { index, chapter ->
            Text("${index + 1}. $chapter", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

internal fun verifiedPlaylistWrites(history: List<WriteEntry>, playlistId: String): List<WriteEntry> =
    history.filter { it.id == playlistId }
