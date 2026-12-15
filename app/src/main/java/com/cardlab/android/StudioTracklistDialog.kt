package com.cardlab.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException

@Composable
internal fun StudioTracklistDialog(
    design: StudioDesign,
    loadTitles: suspend () -> List<String>,
    onApply: (List<StudioLayer>) -> Unit,
    onClose: () -> Unit
) {
    var titles by remember { mutableStateOf("") }
    var header by remember { mutableStateOf(false) }
    var orientation by remember { mutableStateOf(StudioTracklistLayout.Orientation.AUTO) }
    var loading by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<StudioTracklistLayers.Result?>(null) }
    LaunchedEffect(Unit) {
        try {
            val loaded = loadTitles()
            if (loaded.isNotEmpty()) titles = loaded.joinToString("\n")
            else message = "No track details available. Enter or paste one title per line."
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = "Track details unavailable. Enter or paste titles below." }
        finally { loading = false }
    }
    LaunchedEffect(titles, header, orientation, loading) {
        result = null
        if (!loading && titles.isNotBlank()) {
            val input = titles.lines().filter { it.isNotBlank() }
            result = withContext(Dispatchers.Default) {
                StudioTracklistLayers.generate(design.dimensions, input,
                    if (header) design.playlistTitle ?: design.title else null, orientation)
            }
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Generate rear tracklist") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message.isNotEmpty()) Text(message)
                OutlinedTextField(titles, { titles = it; result = null }, enabled = !loading,
                    label = { Text("Tracks (one per line)") }, modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 8)
                Row { Checkbox(header, { header = it; result = null }); Text("Include title header") }
                StudioTracklistLayout.Orientation.values().forEach { option ->
                    FilterChip(selected = orientation == option, onClick = { orientation = option; result = null },
                        label = { Text(option.name.lowercase().replaceFirstChar { it.uppercase() }) })
                }
                result?.let {
                    Text("${it.layout.fontPt} pt · ${it.layout.columns} column(s) · ${if (it.layout.landscape) "Landscape" else "Portrait"}")
                    if (it.layout.readabilityWarning) Text("Small print: below 8 pt. Check readability before printing.", color = MaterialTheme.colorScheme.error)
                }
                if (!loading && titles.isNotBlank() && result == null) Text("Calculating layout, or tracks do not fit at 6 pt.")
                if (design.backLayers.orEmpty().isNotEmpty()) Text("Generate replaces the existing rear layers. Undo restores them.")
            }
        },
        confirmButton = { TextButton(enabled = result != null, onClick = { result?.let { onApply(it.layers) } }) {
            Text(if (result?.layout?.readabilityWarning == true) "Use small print" else "Generate")
        } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } }
    )
}
