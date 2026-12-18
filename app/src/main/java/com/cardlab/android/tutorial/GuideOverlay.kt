package com.cardlab.android.tutorial

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.cardlab.android.Butter
import com.cardlab.android.Cream
import com.cardlab.android.Ink
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class GuideSide { ABOVE, BELOW }

/** Coordinates are pixels in the same safe viewport as the spotlight. */
internal data class GuidePlacement(
    val top: Float,
    val bottom: Float,
    val alignBottom: Boolean,
    val floating: Boolean,
    val cueSide: GuideSide?
) {
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
}

internal fun visibleGuideTarget(bounds: Rect?, viewport: Size): Rect? {
    if (bounds == null || viewport.width <= 0f || viewport.height <= 0f ||
        !listOf(bounds.left, bounds.top, bounds.right, bounds.bottom).all { it.isFinite() }) return null
    val clipped = Rect(
        bounds.left.coerceIn(0f, viewport.width), bounds.top.coerceIn(0f, viewport.height),
        bounds.right.coerceIn(0f, viewport.width), bounds.bottom.coerceIn(0f, viewport.height)
    )
    return clipped.takeIf { it.width >= 1f && it.height >= 1f }
}

/**
 * Use the larger clear side of the target, never cover it if a readable slot exists.
 * Information stays at the far edge to leave the actual work area visible.
 * If the screen is cramped (IME, landscape, a very large target), a compact,
 * scrollable dock is preferable to drawing a hand or arrow over a control.
 */
internal fun guidePlacement(
    height: Float,
    target: Rect?,
    expectsTouch: Boolean,
    margin: Float,
    minimumReadable: Float,
    cueGap: Float
): GuidePlacement {
    val h = height.coerceAtLeast(0f)
    val m = margin.coerceIn(0f, h / 8f)
    val availableAbove = target?.let { (it.top - m).coerceAtLeast(0f) } ?: 0f
    val availableBelow = target?.let { (h - m - it.bottom).coerceAtLeast(0f) } ?: 0f
    val above = availableAbove > availableBelow
    val room = maxOf(availableAbove, availableBelow)
    if (target != null) {
        val gap = if (expectsTouch && room >= minimumReadable + cueGap) cueGap else m
        // Allow a shorter scrollable annotation before resorting to overlap.
        val compactMinimum = minOf(minimumReadable * .65f, h * .25f).coerceAtLeast(1f)
        if (room - gap >= compactMinimum) {
            val side = if (above) GuideSide.ABOVE else GuideSide.BELOW
            val floating = room - gap >= minimumReadable
            val cue = if (expectsTouch && floating && gap == cueGap) side else null
            val maxPanel = maxOf(minimumReadable, h * .52f)
            return if (above) {
                val edge = (target.top - gap).coerceAtLeast(m)
                if (expectsTouch) GuidePlacement(maxOf(m, edge - maxPanel), edge, true, floating, cue)
                else GuidePlacement(m, minOf(edge, m + maxPanel), false, floating, null)
            } else {
                val edge = (target.bottom + gap).coerceAtMost(h - m)
                if (expectsTouch) GuidePlacement(edge, minOf(h - m, edge + maxPanel), false, floating, cue)
                else GuidePlacement(maxOf(edge, h - m - maxPanel), h - m, true, floating, null)
            }
        }
    }
    val dockHeight = minOf(h - 2f * m, maxOf(h * .44f, minimumReadable))
    return if (target != null && above) GuidePlacement(m, m + dockHeight, false, false, null)
    else GuidePlacement(h - m - dockHeight, h - m, true, false, null)
}

/**
 * Native, non-modal coach marks. The Canvas has no pointer handler; the actual
 * app control receives the touch, and only existing workflow events advance a step.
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
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    reviewingEarlier: Boolean = false
) {
    val bounds = step.target?.let(targets::bounds)
    Box(modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        // Keep insets and window-coordinate conversion in one coordinate system.
        var origin by remember { mutableStateOf(Offset.Zero) }
        var viewport by remember { mutableStateOf(Size.Zero) }
        Box(Modifier.fillMaxSize().onGloballyPositioned {
            origin = it.positionInWindow()
            viewport = Size(it.size.width.toFloat(), it.size.height.toFloat())
        }) {
            val target = visibleGuideTarget(bounds?.translate(-origin), viewport)
            val expectsTouch = step.kind in setOf(GuideStepKind.ACTION, GuideStepKind.INPUT)
            val density = LocalDensity.current
            val margin = with(density) { 16.dp.toPx() }
            val readable = with(density) { 156.dp.toPx() } * maxOf(1f, density.fontScale)
            val cueGap = with(density) { 66.dp.toPx() }
            val placement = guidePlacement(viewport.height, target, expectsTouch, margin, readable, cueGap)
            var lastTarget by remember { mutableStateOf<Rect?>(null) }
            SideEffect { if (target != null) lastTarget = target }

            // Keep the previous geometry while the shade fades out, rather than
            // collapsing the spotlight toward the top-left when a screen changes.
            (target ?: lastTarget)?.let { retained ->
                GuideSpotlight(retained, target != null, expectsTouch, step.id, placement.cueSide)
            }

            GuideCalloutLayout(target, expectsTouch, margin, readable, cueGap) {
                GuideCallout(
                    step = step,
                    positionLabel = positionLabel,
                    missingTarget = step.target != null && target == null,
                    floating = placement.floating && target != null,
                    alignBottom = placement.alignBottom,
                    onPause = onPause, onExit = onExit, onSkip = onSkip, onContinue = onContinue,
                    onBack = onBack, reviewingEarlier = reviewingEarlier
                )
            }
        }
    }
}

@Composable
private fun GuideCalloutLayout(
    target: Rect?,
    expectsTouch: Boolean,
    margin: Float,
    readable: Float,
    cueGap: Float,
    content: @Composable () -> Unit
) {
    Layout(content = content, modifier = Modifier.fillMaxSize()) { measurables, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val placement = guidePlacement(h.toFloat(), target, expectsTouch, margin, readable, cueGap)
        val horizontalMargin = minOf(margin.roundToInt(), w / 8)
        val availableWidth = (w - 2 * horizontalMargin).coerceAtLeast(0)
        val panelWidth = minOf(availableWidth, 400.dp.roundToPx())
        val panelHeight = placement.height.roundToInt().coerceIn(0, h)
        val child = measurables.single().measure(
            Constraints(minWidth = panelWidth, maxWidth = panelWidth, maxHeight = panelHeight)
        )
        val y = if (placement.alignBottom) placement.bottom.roundToInt() - child.height
            else placement.top.roundToInt()
        layout(w, h) {
            child.place((w - child.width) / 2, y.coerceIn(0, (h - child.height).coerceAtLeast(0)))
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun GuideCallout(
    step: GuideStep,
    positionLabel: String,
    missingTarget: Boolean,
    floating: Boolean,
    alignBottom: Boolean,
    onPause: () -> Unit,
    onExit: () -> Unit,
    onSkip: () -> Unit,
    onContinue: () -> Unit,
    onBack: (() -> Unit)?,
    reviewingEarlier: Boolean
) {
    val alpha = remember { Animatable(1f) }
    LaunchedEffect(step.id, positionLabel, floating, alignBottom) {
        alpha.snapTo(.35f)
        alpha.animateTo(1f, tween(210, easing = FastOutSlowInEasing))
    }
    val numbers = remember(positionLabel) {
        Regex("\\d+").findAll(positionLabel).mapNotNull { it.value.toIntOrNull() }.toList()
    }
    val fraction = if (numbers.size == 2 && numbers[1] > 0)
        (numbers[0].toFloat() / numbers[1]).coerceIn(0f, 1f) else 0f
    val progress by animateFloatAsState(fraction, tween(260), label = "Guide progress")

    // A transparent annotation in roomy areas; a solid, compact fallback when
    // the target is absent or the viewport cannot guarantee text contrast.
    val surface = if (floating) {
        Modifier.background(Brush.verticalGradient(
            0f to Color.Transparent, .18f to Ink.copy(alpha = .48f),
            .82f to Ink.copy(alpha = .48f), 1f to Color.Transparent
        ), RoundedCornerShape(22.dp))
    } else Modifier.background(Ink, RoundedCornerShape(22.dp))

    val scroll = rememberScrollState()
    LaunchedEffect(step.id, positionLabel) { scroll.scrollTo(0) }
    Column(
        Modifier.fillMaxWidth().graphicsLayer {
            this.alpha = alpha.value
            translationY = (1f - alpha.value) * (if (alignBottom) -6.dp.toPx() else 6.dp.toPx())
        }
            .then(surface).verticalScroll(scroll).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(positionLabel, color = Butter, style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold)
            if (numbers.size == 2 && numbers[1] > 0) {
                LinearProgressIndicator(
                    progress = { progress }, modifier = Modifier.weight(1f).height(4.dp),
                    color = Butter, trackColor = Cream.copy(alpha = .20f)
                )
            }
        }
        Crossfade(targetState = step.instruction, animationSpec = tween(170), label = "Guide annotation") { instruction ->
            Text(instruction, color = Cream, style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.SemiBold,
                shadow = Shadow(Color.Black.copy(alpha = .65f), Offset(0f, 2f), 5f)
            ))
        }
        if (reviewingEarlier) {
            Text("Earlier instruction — your actual progress is unchanged.",
                color = Cream.copy(alpha = .86f), style = MaterialTheme.typography.bodySmall)
        } else if (missingTarget) {
            Text("Find the control on this screen, or minimise the guide to navigate.",
                color = Cream.copy(alpha = .86f), style = MaterialTheme.typography.bodySmall)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            onBack?.let { GuideTextButton("Back", Cream, it) }
            if (step.kind == GuideStepKind.INFORMATION) {
                Button(onClick = onContinue, colors = ButtonDefaults.buttonColors(
                    containerColor = Butter, contentColor = Ink
                ), contentPadding = PaddingValues(horizontal = 17.dp, vertical = 8.dp)) {
                    Text(if (reviewingEarlier) "Next" else "Continue")
                }
            }
            if (step.optional) {
                GuideTextButton("Skip", Butter, onSkip)
            }
            GuideTextButton("Minimise", Cream, onPause)
            GuideTextButton("Exit guide", Cream, onExit)
        }
    }
}

@Composable
private fun GuideTextButton(label: String, color: Color, onClick: () -> Unit) {
    TextButton(onClick = onClick, colors = ButtonDefaults.textButtonColors(contentColor = color),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
        Text(label)
    }
}

@Composable
private fun GuideSpotlight(
    target: Rect,
    visible: Boolean,
    expectsTouch: Boolean,
    stepId: String,
    cueSide: GuideSide?
) {
    val motion = tween<Float>(260, easing = FastOutSlowInEasing)
    val left by animateFloatAsState(target.left, motion, label = "Guide left")
    val top by animateFloatAsState(target.top, motion, label = "Guide top")
    val right by animateFloatAsState(target.right, motion, label = "Guide right")
    val bottom by animateFloatAsState(target.bottom, motion, label = "Guide bottom")
    val shade by animateFloatAsState(if (!visible) 0f else if (expectsTouch) .80f else .60f,
        tween(230), label = "Guide vignette")
    val reveal by animateFloatAsState(if (visible) 1f else 0f, tween(200), label = "Guide contour")

    val phase = remember { Animatable(0f) }
    val handAlpha = remember { Animatable(0f) }
    LaunchedEffect(stepId, visible, cueSide) {
        handAlpha.snapTo(0f)
        phase.snapTo(0f)
        if (visible && cueSide != null) {
            // Wait for the spotlight travel, then demonstrate two gentle presses.
            // End with a small stationary pointer, not a perpetual animation.
            delay(260)
            handAlpha.animateTo(1f, tween(180))
            repeat(2) {
                phase.snapTo(0f)
                phase.animateTo(1f, tween(1050, easing = FastOutSlowInEasing))
                phase.snapTo(0f)
                delay(180)
            }
            handAlpha.animateTo(.78f, tween(350))
        }
    }

    Canvas(Modifier.fillMaxSize()) {
        val rect = visibleGuideTarget(Rect(left, top, right, bottom), size) ?: return@Canvas
        if (reveal <= .001f && shade <= .001f) return@Canvas
        val contour = expandedGuideRect(rect, 4.dp.toPx(), size)
        // A geometrically accurate feather around rectangular and round targets.
        // Layer progressively smaller cutouts; the real control remains undimmed.
        val feather = 15.dp.toPx()
        for ((extra, opacity) in listOf(1f to .77f, .68f to .12f, .34f to .11f, 0f to .10f)) {
            val hole = expandedGuideRect(contour, feather * extra, size)
            clipPath(guideRoundPath(hole), ClipOp.Difference) {
                drawRect(Color.Black.copy(alpha = (shade * opacity).coerceIn(0f, 1f)))
            }
        }
        val radius = guideRadius(contour)
        drawRoundRect(Butter.copy(alpha = .17f * reveal), contour.topLeft, contour.size,
            CornerRadius(radius), style = Stroke(6.dp.toPx()))
        drawRoundRect(Butter.copy(alpha = .97f * reveal), contour.topLeft, contour.size,
            CornerRadius(radius), style = Stroke(2.dp.toPx()))

        if (visible && cueSide != null && handAlpha.value > .001f) {
            // The hand is decorative, intentionally lies outside the highlighted
            // control, and has no gesture recogniser or accessibility node.
            drawGuideHand(contour, cueSide, phase.value, handAlpha.value)
        }
    }
}

private fun expandedGuideRect(rect: Rect, padding: Float, viewport: Size): Rect = Rect(
    (rect.left - padding).coerceIn(0f, viewport.width),
    (rect.top - padding).coerceIn(0f, viewport.height),
    (rect.right + padding).coerceIn(0f, viewport.width),
    (rect.bottom + padding).coerceIn(0f, viewport.height)
)

private fun DrawScope.guideRadius(rect: Rect): Float {
    val shortSide = minOf(rect.width, rect.height)
    val longSide = maxOf(rect.width, rect.height)
    return if (longSide <= shortSide * 1.35f) shortSide / 2f
        else minOf(17.dp.toPx(), shortSide / 2f)
}

private fun DrawScope.guideRoundPath(rect: Rect): Path = Path().apply {
    addRoundRect(RoundRect(rect, CornerRadius(guideRadius(rect))))
}

/** Original CardLAB pointer illustration; fingertip at local coordinate (0, 0). */
private fun DrawScope.drawGuideHand(target: Rect, side: GuideSide, phase: Float, opacity: Float) {
    val u = 1.dp.toPx()
    val above = side == GuideSide.ABOVE
    val direction = if (above) -1f else 1f
    // Choose an off-centre touch position on wide controls so labels stay readable.
    val x = if (target.width > 90f * u) target.right - 24f * u else target.center.x
    val y = if (above) target.top else target.bottom
    val available = if (above) y else size.height - y
    if (available < 52f * u || size.width < 68f * u) return
    val anchor = Offset(x.coerceIn(target.left, target.right), y)
    val handBend = anchor.x > size.width / 2f
    if (anchor.x < 10f * u || anchor.x > size.width - 10f * u) return
    val touch = sin(Math.PI.toFloat() * phase).coerceIn(0f, 1f)
    val lift = (12f - 11f * touch) * u
    val fingertip = anchor + Offset(0f, direction * lift)
    val ripple = ((phase - .40f) / .60f).coerceIn(0f, 1f)
    if (phase >= .40f && ripple < 1f) {
        drawCircle(Butter.copy(alpha = opacity * (1f - ripple) * .75f),
            radius = (6f + 15f * ripple) * u, center = anchor, style = Stroke(1.8f * u))
    }

    // A short curved annotation gives context to the fingertip without drawing
    // across the user's content. Mirror it near the edge.
    val bend = if (handBend) -1f else 1f
    val curve = Path().apply {
        moveTo(anchor.x + bend * 20f * u, y + direction * 51f * u)
        quadraticBezierTo(anchor.x + bend * 30f * u, y + direction * 20f * u,
            anchor.x + bend * 5f * u, y + direction * 6f * u)
    }
    drawPath(curve, Butter.copy(alpha = opacity * .64f),
        style = Stroke(1.8f * u, cap = StrokeCap.Round))

    rotate(if (above) 180f else 0f, pivot = fingertip) {
        val flip = if (above) !handBend else handBend
        scale(if (flip) -1f else 1f, 1f, pivot = fingertip) {
            translate(fingertip.x, fingertip.y) {
                val hand = Path().apply {
                    moveTo(0f, 3f * u)
                    cubicTo(0f, -2f * u, 8f * u, -2f * u, 8f * u, 3f * u)
                    lineTo(8f * u, 15f * u)
                    cubicTo(11f * u, 10f * u, 17f * u, 11f * u, 18f * u, 16f * u)
                    cubicTo(21f * u, 12f * u, 27f * u, 15f * u, 27f * u, 20f * u)
                    cubicTo(31f * u, 18f * u, 34f * u, 22f * u, 34f * u, 26f * u)
                    lineTo(34f * u, 30f * u)
                    cubicTo(34f * u, 38f * u, 28f * u, 43f * u, 20f * u, 43f * u)
                    lineTo(13f * u, 43f * u)
                    cubicTo(7f * u, 42f * u, 4f * u, 36f * u, -2f * u, 30f * u)
                    lineTo(-9f * u, 23f * u)
                    cubicTo(-12f * u, 17f * u, -6f * u, 13f * u, -2f * u, 18f * u)
                    lineTo(0f, 20f * u)
                    close()
                }
                translate(1.5f * u, 2.5f * u) { drawPath(hand, Color.Black.copy(alpha = .28f * opacity)) }
                drawPath(hand, Cream.copy(alpha = opacity))
                drawPath(hand, Ink.copy(alpha = opacity),
                    style = Stroke(1.5f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}
