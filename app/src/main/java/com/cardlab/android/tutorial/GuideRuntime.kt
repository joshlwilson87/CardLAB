package com.cardlab.android.tutorial

import androidx.compose.runtime.*

/** Main-thread UI coordinator. Event tickets are valid only for one activation and step. */
@Stable
class GuideRuntime(private val store: GuideProgressStore) {
    val targets = GuideTargets()
    private var controller: GuideController? = null
    private var generation = 0L
    var trackedJobId by mutableStateOf<String?>(null)
        private set
    var progress by mutableStateOf<GuideProgress?>(null)
        private set
    var step by mutableStateOf<GuideStep?>(null)
        private set

    var trackedPlaylistId by mutableStateOf<String?>(null)
        private set

    fun acceptPlaylist(ticket: Ticket, playlistId: String): Boolean {
        if (playlistId.isBlank() || ticket.generation != generation) return false
        if (controller?.acceptEvent(ticket.stepId, "playlist.opened") != true) return false
        trackedPlaylistId = playlistId
        publish()
        return true
    }

    data class Ticket internal constructor(val generation: Long, val stepId: String)

    fun start(definition: GuideDefinition, facts: Set<String> = emptySet()) {
        pause()
        trackedPlaylistId = null
        trackedJobId = null
        controller = GuideController(definition).also { it.start(facts) }
        publish()
    }

    fun resume(definition: GuideDefinition, facts: Set<String> = emptySet()): Boolean {
        val saved = store.load(definition) ?: return false
        if (saved.status != GuideStatus.PAUSED) return false
        pause()
        trackedJobId = store.loadJobId(definition.id)
        trackedPlaylistId = store.loadPlaylistId(definition.id)
        controller = GuideController(definition).also {
            if (!it.restore(saved)) return false
            it.resume(facts)
        }
        publish()
        return true
    }

    fun ticket(): Ticket? = step?.takeIf { progress?.status == GuideStatus.ACTIVE }
        ?.let { Ticket(generation, it.id) }

    fun accept(ticket: Ticket, event: String, facts: Set<String> = emptySet()): Boolean {
        if (ticket.generation != generation) return false
        if (controller?.acceptEvent(ticket.stepId, event, facts) != true) return false
        publish()
        return true
    }

    fun acceptSubmission(ticket: Ticket, jobId: String): Boolean {
        if (jobId.isBlank() || ticket.generation != generation) return false
        if (controller?.acceptEvent(ticket.stepId, "job.submitted") != true) return false
        trackedJobId = jobId
        publish()
        return true
    }

    fun skip(facts: Set<String> = emptySet()) {
        if (controller?.skipOptional(facts) == true) publish()
    }

    fun pause() {
        controller?.pause()
        publish()
    }

    fun exit() {
        progress?.let { store.clear(it.guideId) }
        controller?.exit()
        controller = null
        trackedPlaylistId = null
        trackedJobId = null
        publish()
    }

    private fun publish() {
        generation++
        progress = controller?.progress
        step = controller?.currentStep
        progress?.let { store.save(it, trackedJobId, trackedPlaylistId) }
    }
}

val LocalGuideRuntime = staticCompositionLocalOf<GuideRuntime?> { null }

@Composable
fun GuideHost(runtime: GuideRuntime, positionLabel: String, facts: () -> Set<String> = { emptySet() },
              content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalGuideRuntime provides runtime, LocalGuideTargets provides runtime.targets) {
        androidx.compose.foundation.layout.Box {
            content()
            val step = runtime.step
            if (step != null && runtime.progress?.status == GuideStatus.ACTIVE) {
                GuideOverlay(step, positionLabel, runtime.targets,
                    onPause = runtime::pause, onExit = runtime::exit,
                    onSkip = { runtime.skip(facts()) },
                    onContinue = {
                        if (step.kind == GuideStepKind.INFORMATION) {
                            runtime.ticket()?.let { runtime.accept(it, step.completionEvent, facts()) }
                        }
                    })
            }
        }
    }
}
