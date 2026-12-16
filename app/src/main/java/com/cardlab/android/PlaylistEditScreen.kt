package com.cardlab.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Host owns loading, uploads, save execution and navigation. */
@Composable
internal fun PlaylistEditScreen(
    draft: YotoPlaylistEditDraft,
    busy: Boolean,
    saveEnabled: Boolean,
    error: String?,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onAdd: () -> Unit,
    onReplace: (Int) -> Unit,
    onSpotify: (() -> Unit)? = null,
    revision: Int = 0
) {
    var changes by remember(draft) { mutableStateOf(0) }
    var discard by remember(draft) { mutableStateOf(false) }
    var renameIndex by remember(draft) { mutableStateOf<Int?>(null) }
    var name by remember(draft) { mutableStateOf("") }
    val titles = remember(draft, changes, revision) {
        List(draft.size) { draft.trackTitle(it) }
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Edit playlist", style = MaterialTheme.typography.headlineSmall)
        Text(draft.title, style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                if (changes > 0 || revision > 0) discard = true else onCancel()
            }, enabled = !busy) { Text("Cancel") }
            Button(onClick = onSave, enabled = !busy && saveEnabled && titles.isNotEmpty()) { Text("Save") }
            OutlinedButton(onClick = onAdd, enabled = !busy) { Text("Add audio") }
        }
        onSpotify?.let { action ->
            OutlinedButton(onClick = action, enabled = !busy) { Text("Import from Spotify") }
        }
        if (!saveEnabled && error == null) Text("Saving is disabled until playlist update testing is complete.", style = MaterialTheme.typography.bodySmall)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(titles.indices.toList()) { index ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${index + 1}. ${titles[index]}")
                        Row {
                            TextButton(onClick = { draft.move(index, index - 1); changes++ },
                                enabled = !busy && index > 0) { Text("Up") }
                            TextButton(onClick = { draft.move(index, index + 1); changes++ },
                                enabled = !busy && index < titles.lastIndex) { Text("Down") }
                            TextButton(onClick = { name = titles[index]; renameIndex = index },
                                enabled = !busy) { Text("Rename") }
                        }
                        Row {
                            TextButton(onClick = { onReplace(index) }, enabled = !busy) { Text("Replace audio") }
                            TextButton(onClick = { draft.remove(index); changes++ }, enabled = !busy) { Text("Remove") }
                        }
                    }
                }
            }
        }
    }
    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text("Discard changes?") },
        text = { Text("Your existing Yoto playlist will not be changed.") },
        confirmButton = { TextButton(onClick = onCancel) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("Keep editing") } }
    )
    renameIndex?.let { index ->
        AlertDialog(
            onDismissRequest = { renameIndex = null },
            title = { Text("Rename track") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    draft.rename(index, name.trim()); changes++; renameIndex = null
                }, enabled = name.isNotBlank() && !busy) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renameIndex = null }) { Text("Cancel") } }
        )
    }
}
