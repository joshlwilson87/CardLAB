package com.cardlab.android.tutorial

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp

/**
 * Non-modal spotlight: the real controls remain interactive. The canvas has no
 * pointer handler, so taps and text entry are delivered to the underlying UI.
 * The instruction card alone handles its own controls.
 */
@Composable
fun GuideOverlay(
    step: GuideStep,
    positionLabel: String,
    targets: GuideTargets,
    onPause: () -> Unit,
    onExit: () -> Unit,
    onSkip: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier
) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val bounds = step.target?.let(targets::bounds)
    BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned {
        origin = it.positionInWindow()
    }) {
        val target = bounds?.translate(-origin)?.takeIf { it.width > 0f && it.height > 0f }
        val density = androidx.compose.ui.platform.LocalDensity.current
        val heightPx = with(density) { maxHeight.toPx() }
        val cardAlignment = if (target != null && target.center.y > heightPx / 2)
            Alignment.TopCenter else Alignment.BottomCenter
        if (target != null) {
            Canvas(Modifier.fillMaxSize()) {
                val padding = 5.dp.toPx()
                val left = (target.left - padding).coerceIn(0f, size.width)
                val right = (target.right + padding).coerceIn(left, size.width)
                val top = (target.top - padding).coerceIn(0f, size.height)
                val bottom = (target.bottom + padding).coerceIn(top, size.height)
                val shade = Color.Black.copy(alpha = .65f)
                fun band(x: Float, y: Float, w: Float, h: Float) {
                    if (w > 0f && h > 0f) drawRect(shade, Offset(x, y), Size(w, h))
                }
                band(0f, 0f, size.width, top)
                band(0f, bottom, size.width, size.height - bottom)
                band(0f, top, left, bottom - top)
                band(right, top, size.width - right, bottom - top)
                if (right > left && bottom > top) {
                    drawRect(Color.White, Offset(left, top), Size(right - left, bottom - top),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                }
            }
        }
        Card(
            modifier = Modifier.align(cardAlignment).safeDrawingPadding().imePadding().padding(12.dp).widthIn(max = 440.dp)
                .fillMaxWidth().heightIn(max = maxHeight * .45f),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(positionLabel, style = MaterialTheme.typography.labelMedium)
                Text(step.instruction, style = MaterialTheme.typography.bodyLarge)
                if (step.target != null && target == null) {
                    Text("Find the control on this screen, or pause the guide to navigate.",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (step.kind == GuideStepKind.INFORMATION) {
                    Button(onClick = onContinue) { Text("Continue") }
                }
                if (step.optional) TextButton(onClick = onSkip) { Text("Skip step") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onPause) { Text("Pause") }
                    TextButton(onClick = onExit) { Text("Exit guide") }
                }
            }
        }
    }
}
