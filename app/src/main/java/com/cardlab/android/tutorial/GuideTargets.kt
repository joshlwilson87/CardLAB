package com.cardlab.android.tutorial

import androidx.compose.runtime.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

/** Window-relative targets. A disposed registration cannot remove its replacement. */
@Stable
class GuideTargets {
    private data class Entry(val owner: Any, val bounds: Rect)
    private val entries = mutableStateMapOf<String, Entry>()

    fun bounds(id: String): Rect? = entries[id]?.bounds
        ?: entries.entries.asSequence()
            .filter { it.key.startsWith("$id.") }
            .map { it.value.bounds }
            .filter { it.width > 0f && it.height > 0f }
            .minWithOrNull(compareBy<Rect> { it.top }.thenBy { it.left })

    fun register(id: String, owner: Any, bounds: Rect) {
        if (bounds.width > 0f && bounds.height > 0f) {
            entries[id] = Entry(owner, bounds)
        } else remove(id, owner)
    }

    fun remove(id: String, owner: Any) {
        if (entries[id]?.owner === owner) entries.remove(id)
    }
}

val LocalGuideTargets = staticCompositionLocalOf<GuideTargets?> { null }

/** Attach to the real clickable or editable control, not a duplicate tutorial button. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.guideTarget(id: String): Modifier = composed {
    val registry = LocalGuideTargets.current
    if (registry == null) return@composed this
    val owner = remember(registry, id) { Any() }
    val runtime = LocalGuideRuntime.current
    val requester = remember { BringIntoViewRequester() }
    var positioned by remember { mutableStateOf(false) }
    val activeTarget = runtime?.presentationStep?.target
    LaunchedEffect(activeTarget, runtime?.progress?.status, runtime?.minimised, positioned) {
        if (positioned && activeTarget == id && runtime?.progress?.status == GuideStatus.ACTIVE && runtime?.minimised != true) {
            requester.bringIntoView()
        }
    }
    DisposableEffect(registry, id, owner) {
        onDispose { registry.remove(id, owner) }
    }
    this.bringIntoViewRequester(requester).onGloballyPositioned { coordinates ->
        positioned = coordinates.isAttached
        if (coordinates.isAttached) registry.register(id, owner, coordinates.boundsInWindow())
        else registry.remove(id, owner)
    }
}
