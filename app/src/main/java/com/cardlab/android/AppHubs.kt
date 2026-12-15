package com.cardlab.android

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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun HubHeader(title: String, onBack: (() -> Unit)? = null, onSettings: (() -> Unit)? = null, showTitle: Boolean = true) {
    if (!showTitle && onBack == null && onSettings == null) return
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) TextButton(onClick = onBack) { Text("Back") }
        if (showTitle) Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        else Spacer(Modifier.weight(1f))
        if (onSettings != null) TextButton(onClick = onSettings) { Text("Settings") }
    }
}

@Composable
internal fun HomeHeader(onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BrandHeader(Modifier.weight(1f))
        TextButton(onClick = onSettings) { Text("Settings") }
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
internal fun HomeHub(draftTitle: String?, jobs: List<PlaylistJobUi>, history: List<WriteEntry>,
    onCreate: () -> Unit, onWrite: () -> Unit, onRead: () -> Unit, onStudio: () -> Unit,
    onJobs: () -> Unit, onPodcasts: () -> Unit, onHistory: () -> Unit, historyRow: @Composable (WriteEntry) -> Unit
) = HubContent {
    val unfinished = jobs.filter { it.canRetry || it.canCancel || it.canReconcile }
    if (draftTitle != null || unfinished.isNotEmpty()) {
        Text("Continue making", style = MaterialTheme.typography.titleLarge)
        if (draftTitle != null) ActionTile("Resume playlist", draftTitle, Sky, onCreate, Modifier.fillMaxWidth(), compact = true)
        if (unfinished.isNotEmpty()) {
            val description = if (unfinished.size == 1) unfinished.first().title else "${unfinished.size} jobs need attention"
            ActionTile("Playlist jobs", description, Lavender, onJobs, Modifier.fillMaxWidth(), compact = true)
        }
    }
    Text("Quick actions", style = MaterialTheme.typography.titleLarge)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (draftTitle == null) ActionTile("Create a playlist", "Use your audio", Sky, onCreate, Modifier.weight(1f).fillMaxHeight(), compact = true)
        else ActionTile("Manage podcasts", "Feeds and episodes", Sky, onPodcasts, Modifier.weight(1f).fillMaxHeight(), compact = true)
        ActionTile("Make a card", "Choose a playlist", Butter, onWrite, Modifier.weight(1f).fillMaxHeight(), compact = true)
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionTile("Design a label", "Open Studio", Lavender, onStudio, Modifier.weight(1f).fillMaxHeight(), compact = true)
        ActionTile("Read a card", "Identify content", Mint, onRead, Modifier.weight(1f).fillMaxHeight(), compact = true)
    }
    if (history.isNotEmpty() || jobs.any { it.canOpenPlaylist }) {
        Text("Recent activity", style = MaterialTheme.typography.titleLarge)
        jobs.firstOrNull { it.canOpenPlaylist }?.let {
            TextButton(onClick = onJobs) { Text("Playlist verified · ${it.title}") }
        }
        history.take(2).forEach { historyRow(it) }
        if (history.isNotEmpty()) TextButton(onClick = onHistory) { Text("View write history") }
    }
}

@Composable
internal fun CreateHubContent(draftTitle: String?, jobs: List<PlaylistJobUi>,
    onPlaylist: () -> Unit, onPodcasts: () -> Unit, onJobs: () -> Unit
) = HubContent {
    ActionTile(if (draftTitle == null) "Create a playlist" else "Resume playlist",
        draftTitle ?: "Start with Spotify, a track list or local audio", Sky, onPlaylist, Modifier.fillMaxWidth())
    ActionTile("Podcasts", "Manage feeds and episodes", Mint, onPodcasts, Modifier.fillMaxWidth())
    ActionTile("Playlist jobs", if (jobs.isEmpty()) "Track playlist processing" else "${jobs.size} saved jobs",
        Lavender, onJobs, Modifier.fillMaxWidth())
}

@Composable
internal fun CardsHub(onWrite: () -> Unit, onRead: () -> Unit, onCopy: () -> Unit,
    onManage: () -> Unit, onReset: () -> Unit, onHistory: () -> Unit
) = HubContent {
    ActionTile("Write a card", "Choose a playlist", Butter, onWrite, Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionTile("Read a card", "Identify content", Mint, onRead, Modifier.weight(1f).fillMaxHeight(), compact = true)
        ActionTile("Copy a card", "Use a linked personal card", Coral, onCopy, Modifier.weight(1f).fillMaxHeight(), compact = true)
    }
    HorizontalDivider()
    Text("Card maintenance", style = MaterialTheme.typography.titleMedium)
    OutlinedButton(onClick = onReset, modifier = Modifier.fillMaxWidth()) { Text("Reset reusable card") }
    TextButton(onClick = onManage, modifier = Modifier.fillMaxWidth()) { Text("More card tools") }
    OutlinedButton(onClick = onHistory, modifier = Modifier.fillMaxWidth()) { Text("Write history") }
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
    designs: List<StudioDesign>, cardActions: PlaylistCardActions, canEditArtwork: Boolean, onArtwork: () -> Unit,
    onNewDesign: () -> Unit, onDesign: (StudioDesign) -> Unit, onDirect: () -> Unit, onDonor: () -> Unit
) = HubContent {
    PlaylistRow(playlist)
    HorizontalDivider()
    Text("Cards", style = MaterialTheme.typography.titleLarge)
    val writes = verifiedPlaylistWrites(history, playlist.id)
    Text(if (writes.isEmpty()) "No verified writes recorded for this playlist."
        else "${writes.size} verified ${if (writes.size == 1) "write" else "writes"} in local history. Verification checks the data stored on the card.",
        style = MaterialTheme.typography.bodyMedium)
    if (cardActions.canUseDonor) {
        Button(onClick = onDonor, modifier = Modifier.fillMaxWidth()) { Text("Write with a linked donor card") }
    }
    if (cardActions.directPayload != null) {
        Text("Experimental direct write supports blank and previously verified generic cards. Test playback separately.",
            style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = onDirect, modifier = Modifier.fillMaxWidth()) { Text("Write to a generic card") }
    }

    HorizontalDivider()
    Text("Labels", style = MaterialTheme.typography.titleLarge)
    designs.forEach { design -> TextButton(onClick = { onDesign(design) }) { Text(design.title) } }
    OutlinedButton(onClick = onNewDesign, modifier = Modifier.fillMaxWidth()) { Text("Design a label") }

    HorizontalDivider()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Playlist content", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        if (canEditArtwork) TextButton(onClick = onArtwork) { Text("Change artwork") }
    }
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
