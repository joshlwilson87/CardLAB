package com.cardlab.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun StudioTracklistDialog(
    design: StudioDesign,
    loadTitles: suspend () -> List<StudioTrackMetadata>,
    onApply: (List<StudioLayer>) -> Unit,
    onClose: () -> Unit
) {
    val inputLimit = 20_000
    var inputTooLong by remember { mutableStateOf(false) }
    var titles by rememberSaveable { mutableStateOf("") }
    var edited by rememberSaveable { mutableStateOf(false) }
    var singleLine by rememberSaveable { mutableStateOf(false) }
    var header by rememberSaveable { mutableStateOf(false) }
    var orientation by rememberSaveable { mutableStateOf(StudioTracklistLayout.Orientation.AUTO) }
    var loading by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }
    var metadata by remember { mutableStateOf(emptyList<StudioTrackMetadata>()) }
    var showArtist by rememberSaveable { mutableStateOf(false) }
    var showDuration by rememberSaveable { mutableStateOf(false) }
    var calculated by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<StudioTracklistLayers.Result?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val style = design.style(true)
    val colors = listOfNotNull(style.color, style.end).map { Color(it).luminance() }
    val blackContrast = (colors.min() + .05f) / .05f
    val whiteContrast = 1.05f / (colors.max() + .05f)
    val lightPanel = maxOf(blackContrast, whiteContrast) < 4.5f
    val ink = if (lightPanel || blackContrast >= whiteContrast) android.graphics.Color.BLACK else android.graphics.Color.WHITE

    LaunchedEffect(design.playlistId) {
        try {
            metadata = loadTitles()
            message = when {
                metadata.isEmpty() -> "No track details available. Enter or paste one title per line."
                metadata.any { it.placeholder } -> "Yoto returned some entries without titles. Check and replace the placeholders."
                else -> ""
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = "Track details unavailable. Enter or paste titles below." }
        finally { loading = false }
    }
    LaunchedEffect(metadata, showArtist, showDuration) {
        if (!edited && metadata.isNotEmpty()) {
            val formatted = metadata.joinToString("\n") { track ->
                listOfNotNull(track.title, track.artist?.takeIf { showArtist },
                    track.seconds?.takeIf { showDuration }?.let { seconds ->
                        String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
                    }).joinToString(" · ")
            }
            inputTooLong = formatted.length > inputLimit
            titles = if (inputTooLong) "" else formatted
        }
    }
    LaunchedEffect(titles, header, orientation, design.dimensions, ink, singleLine) {
        calculated = false
        result = null
        if (titles.isNotBlank()) {
            result = withContext(Dispatchers.Default) {
                StudioTracklistLayers.generate(design.dimensions, titles.lines().filter { it.isNotBlank() },
                    if (header) design.playlistTitle ?: design.title else null, orientation, color = ink, singleLine = singleLine)
            }
            calculated = true
        }
    }
    fun artwork(result: StudioTracklistLayers.Result): List<StudioLayer> {
        if (!lightPanel) return result.layers
        val d = design.dimensions
        val x = (d.bleed / d.printWidth).toFloat()
        val y = (d.bleed / d.printHeight).toFloat()
        return listOf(StudioLayer(kind = StudioLayerKind.RECTANGLE, x = x, y = y,
            width = 1 - 2 * x, height = 1 - 2 * y, color = android.graphics.Color.WHITE,
            radius = (d.printRadius / d.printWidth).toFloat())) + result.layers
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Generate rear tracklist") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message.isNotEmpty()) Text(message)
                if (inputTooLong) Text("Input exceeds the tracklist editor limit. Shorten the titles or remove optional details.")
                OutlinedTextField(titles, { update ->
                    inputTooLong = update.length > inputLimit
                    if (!inputTooLong) {
                        titles = update
                        edited = true
                        result = null
                        calculated = false
                    }
                },
                    label = { Text("Tracks (one per line)") }, modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 8)
                if (!edited && metadata.any { it.artist != null || it.seconds != null }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(showArtist, { showArtist = !showArtist }, label = { Text("Artist") })
                        FilterChip(showDuration, { showDuration = !showDuration }, label = { Text("Duration") })
                    }
                }
                FilterChip(singleLine, { singleLine = !singleLine; result = null; calculated = false }, label = { Text("Single-line track names (…)" ) })
                FilterChip(header, { header = !header; result = null; calculated = false }, label = { Text("Title header") })
                StudioTracklistLayout.Orientation.values().forEach { option ->
                    FilterChip(selected = orientation == option, onClick = { orientation = option; result = null; calculated = false },
                        label = { Text(option.name.lowercase().replaceFirstChar { it.uppercase() }) })
                }
                result?.let {
                    val preview = remember(it, design) { design.copy(backLayers = artwork(it)) }
                    val d = design.dimensions
                    Canvas(Modifier.fillMaxWidth().height(150.dp)) {
                        val w = StudioGeometry.points(d.printWidth)
                        val h = StudioGeometry.points(d.printHeight)
                        val scale = minOf(size.width / w, size.height / h)
                        val canvas = drawContext.canvas.nativeCanvas
                        canvas.save()
                        canvas.translate((size.width - w * scale) / 2, (size.height - h * scale) / 2)
                        canvas.scale(scale, scale)
                        StudioLayerRenderer.draw(canvas, preview, emptyMap(), back = true)
                        canvas.restore()
                    }
                    Text("${it.layout.fontPt} pt · ${it.layout.columns} column(s) · ${if (it.layout.landscape) "Landscape" else "Portrait"}")
                    if (header && it.layout.headerPt == 0.0) Text("Header removed to make room for the tracklist.")
                    if (it.layout.readabilityWarning) Text("Small print below 8 pt. Check readability at actual size.", color = MaterialTheme.colorScheme.error)
                }
                if (titles.isNotBlank() && result == null) {
                    Text(if (calculated) "The full tracklist does not fit at 6 pt. Try Auto orientation or shorter titles."
                        else "Measuring tracklist…")
                }
            }
        },
        confirmButton = { TextButton(enabled = result != null && !inputTooLong, onClick = {
            result?.let { if (design.backLayers.orEmpty().isNotEmpty()) confirm = true else onApply(artwork(it)) }
        }) { Text(if (result?.layout?.readabilityWarning == true) "Use small print" else "Generate") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } }
    )
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false }, title = { Text("Replace rear artwork?") },
        text = { Text("The tracklist replaces the rear layers. Undo restores them.") },
        confirmButton = { TextButton(onClick = { confirm = false; result?.let { onApply(artwork(it)) } }) { Text("Replace") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
    )
}
