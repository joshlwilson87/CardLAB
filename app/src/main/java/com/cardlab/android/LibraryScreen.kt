package com.cardlab.android

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal enum class LibraryFilter(val label: String) {
    ALL("All"), PLAYLISTS("Playlists"), PODCASTS("Podcasts")
}
internal enum class LibrarySort(val label: String) {
    TITLE_ASC("Title A–Z"), TITLE_DESC("Title Z–A"), UPDATED("Recently updated")
}
internal enum class LibraryAction(val label: String) {
    EDIT("Edit playlist"), WRITE("Write to card"), DESIGN("Design a label"), RENAME("Rename"), ARTWORK("Change artwork"), DELETE("Delete")
}

internal fun libraryItems(items: List<Playlist>, query: String, filter: LibraryFilter, sort: LibrarySort): List<Playlist> {
    val filtered = items.filter { item ->
        item.title.contains(query.trim(), ignoreCase = true) && when (filter) {
            LibraryFilter.ALL -> true
            LibraryFilter.PLAYLISTS -> !item.podcast
            LibraryFilter.PODCASTS -> item.podcast
        }
    }
    val title = compareBy<Playlist, String>(String.CASE_INSENSITIVE_ORDER) { it.title }.thenBy { it.id }
    return when (sort) {
        LibrarySort.TITLE_ASC -> filtered.sortedWith(title)
        LibrarySort.TITLE_DESC -> filtered.sortedWith(title.reversed())
        LibrarySort.UPDATED -> filtered.sortedWith(compareByDescending<Playlist> { it.updatedAt ?: Long.MIN_VALUE }.then(title))
    }
}

internal fun recentLibraryItems(items: List<Playlist>, openedIds: List<String>): List<Playlist> {
    val byId = items.associateBy(Playlist::id)
    return (openedIds.mapNotNull(byId::get) + items.filter { it.updatedAt != null }
        .sortedByDescending { it.updatedAt }).distinctBy(Playlist::id).take(3)
}

@Composable
internal fun OverflowButton(description: String = "More options", onClick: () -> Unit) {
    IconButton(onClick, modifier = Modifier.semantics { contentDescription = description }) {
        Text("⋮", style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun LibraryScreen(
    library: Library,
    connected: Boolean,
    busy: Boolean,
    onConnect: () -> Unit,
    onRefresh: () -> Unit,
    onOpen: (Playlist) -> Unit,
    onAction: (Playlist, LibraryAction) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
    var sort by rememberSaveable { mutableStateOf(LibrarySort.TITLE_ASC) }
    var sortMenu by remember { mutableStateOf(false) }
    var revealedId by rememberSaveable { mutableStateOf<String?>(null) }
    val visible = remember(library.playlists, query, filter, sort) {
        libraryItems(library.playlists, query, filter, sort)
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!connected) {
            Text("Connect Yoto to see your library.")
            Button(onClick = onConnect, enabled = !busy) { Text("Connect Yoto") }
            return@Column
        }
        val keyboard = LocalSoftwareKeyboardController.current
        OutlinedTextField(query, { query = it }, label = { Text("Search your library") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }), modifier = Modifier.fillMaxWidth())
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 12.dp)) {
            item(key = "library-controls") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            OutlinedButton(onClick = { sortMenu = true }) { Text("Sort: ${sort.label}") }
                            DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                                LibrarySort.entries.forEach { option ->
                                    DropdownMenuItem(text = { Text(option.label) }, onClick = { sort = option; sortMenu = false })
                                }
                            }
                        }
                        TextButton(onClick = onRefresh, enabled = !busy) { Text("Refresh") }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LibraryFilter.entries.forEach { option ->
                            FilterChip(selected = filter == option, onClick = { filter = option }, label = { Text(option.label) })
                        }
                    }
                    if (library.cached) Text("Showing your saved library", style = MaterialTheme.typography.bodySmall)
                    if (visible.isEmpty() && !busy) Text(
                        if (query.isBlank() && filter == LibraryFilter.ALL) "Your library is empty." else "No items match.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            items(visible, key = Playlist::id) { playlist ->
                var more by remember { mutableStateOf(false) }
                Column {
                    Row(
                        Modifier.pointerInput(playlist.id, busy) {
                            if (!busy) {
                                var distance = 0f
                                detectHorizontalDragGestures(onDragStart = { distance = 0f }, onDragEnd = {
                                    if (distance < -48.dp.toPx()) revealedId = playlist.id
                                    else if (distance > 48.dp.toPx() && revealedId == playlist.id) revealedId = null
                                }) { change, amount ->
                                    change.consume()
                                    distance += amount
                                }
                            }
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.weight(1f)) { PlaylistRow(playlist) { onOpen(playlist) } }
                        Box {
                            OverflowButton("Actions for ${playlist.title}") { more = true }
                            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                                LibraryAction.entries.filter { it != LibraryAction.EDIT || !playlist.podcast }.forEach { action ->
                                    DropdownMenuItem(text = { Text(action.label) }, enabled = !busy, onClick = {
                                        more = false
                                        revealedId = null
                                        onAction(playlist, action)
                                    })
                                }
                            }
                        }
                    }
                    if (revealedId == playlist.id) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { revealedId = null }) { Text("Hide") }
                        Button(onClick = { revealedId = null; onAction(playlist, LibraryAction.DELETE) }, enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError)) { Text("Delete") }
                    }
                }
            }
        }
    }
}
