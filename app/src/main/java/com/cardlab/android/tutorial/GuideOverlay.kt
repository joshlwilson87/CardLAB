package com.cardlab.android.tutorial

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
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
        val accent = Color(0xFFFFD66B)
        val ink = Color(0xFFFFF8E7)
        val panel = Color(0xFF20242C)
        val tapCue = remember { Animatable(0f) }
        LaunchedEffect(step.id, target != null) {
            tapCue.snapTo(0f)
            if (target != null && step.kind == GuideStepKind.ACTION) {
                tapCue.animateTo(1f, keyframes { durationMillis = 1100; 0f at 0; 1f at 250; 1f at 850; 0f at 1100 })
            }
        }
        val shade by animateFloatAsState(if (target != null) .76f else 0f, tween(220), label = "guide shade")
        val left by animateFloatAsState(target?.left ?: 0f, tween(240), label = "spotlight left")
        val top by animateFloatAsState(target?.top ?: 0f, tween(240), label = "spotlight top")
        val right by animateFloatAsState(target?.right ?: 0f, tween(240), label = "spotlight right")
        val bottom by animateFloatAsState(target?.bottom ?: 0f, tween(240), label = "spotlight bottom")
        if (target != null) {
            Canvas(Modifier.fillMaxSize()) {
                val padding = 5.dp.toPx()
                val l = (left - padding).coerceIn(0f, size.width)
                val t = (top - padding).coerceIn(0f, size.height)
                val r = (right + padding).coerceIn(l, size.width)
                val b = (bottom + padding).coerceIn(t, size.height)
                val radius = minOf(18.dp.toPx(), (r-l)/2, (b-t)/2)
                val cutout = Path().apply {
                    addRoundRect(RoundRect(Rect(l,t,r,b), CornerRadius(radius)))
                }
                clipPath(cutout, ClipOp.Difference) {
                    drawRect(Brush.radialGradient(
                        colors = listOf(Color.Black.copy(alpha = shade * .32f), Color.Black.copy(alpha = shade)),
                        center = Offset((l+r)/2,(t+b)/2),
                        radius = maxOf(size.width, size.height) * .48f
                    ))
                }
                if (r > l && b > t) {
                    drawRoundRect(accent.copy(alpha = .25f), Offset(l,t), Size(r-l,b-t),
                        CornerRadius(radius), style = Stroke(7.dp.toPx()))
                    drawRoundRect(accent, Offset(l,t), Size(r-l,b-t),
                        CornerRadius(radius), style = Stroke(2.dp.toPx()))
                    if (step.kind == GuideStepKind.ACTION && tapCue.value > 0f) {
                        val x = ((l+r)/2 + 8.dp.toPx()).coerceIn(0f, size.width-38.dp.toPx())
                        val y = (b - 10.dp.toPx()).coerceIn(0f, size.height-48.dp.toPx())
                        translate(x, y + (1f-tapCue.value)*8.dp.toPx()) {
                            val u = 1.dp.toPx()
                            val hand = Path().apply {
                                moveTo(0f, 20*u); lineTo(0f, 0f)
                                quadraticBezierTo(0f,-6*u,5*u,-6*u)
                                quadraticBezierTo(10*u,-6*u,10*u,0f)
                                lineTo(10*u,12*u)
                                quadraticBezierTo(17*u,6*u,20*u,14*u)
                                quadraticBezierTo(27*u,10*u,30*u,19*u)
                                lineTo(30*u,29*u)
                                quadraticBezierTo(30*u,39*u,21*u,42*u)
                                lineTo(11*u,42*u); lineTo(-7*u,23*u)
                                quadraticBezierTo(-10*u,16*u,-4*u,16*u)
                                close()
                            }
                            drawPath(hand, ink.copy(alpha = tapCue.value))
                            drawPath(hand, panel.copy(alpha = tapCue.value), style = Stroke(1.5*u))
                        }
                    }
                }
            }
        }
        Card(
            modifier = Modifier.align(cardAlignment).safeDrawingPadding().imePadding().padding(12.dp).widthIn(max = 440.dp)
                .fillMaxWidth().heightIn(max = maxHeight * .45f),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = panel.copy(alpha = .94f), contentColor = ink),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(positionLabel, style = MaterialTheme.typography.labelMedium, color = accent)
                val numbers = Regex("\\d+").findAll(positionLabel).map { it.value.toIntOrNull() ?: 0 }.toList()
                if (numbers.size == 2 && numbers[1] > 0) {
                    val progress by animateFloatAsState((numbers[0].toFloat()/numbers[1]).coerceIn(0f,1f), tween(240), label = "guide progress")
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
                Crossfade(targetState = step.instruction, animationSpec = tween(180), label = "guide instruction") { instruction ->
                    Text(instruction, style = MaterialTheme.typography.bodyMedium)
                }
                if (step.target != null && target == null) {
                    Text("Find the control on this screen, or pause the guide to navigate.",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (step.kind == GuideStepKind.INFORMATION) {
                    Button(onClick = onContinue) { Text("Continue") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (step.optional) TextButton(onClick = onSkip, colors = ButtonDefaults.textButtonColors(contentColor = accent)) { Text("Skip") }
                    TextButton(onClick = onPause, colors = ButtonDefaults.textButtonColors(contentColor = ink)) { Text("Pause") }
                    TextButton(onClick = onExit, colors = ButtonDefaults.textButtonColors(contentColor = ink)) { Text("Exit guide") }
                }
            }
        }
    }
}
