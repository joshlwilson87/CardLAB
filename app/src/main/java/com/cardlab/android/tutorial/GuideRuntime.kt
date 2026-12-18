package com.cardlab.android.tutorial

import androidx.compose.runtime.*

/** Main-thread UI coordinator. Event tickets are valid only for one activation and step. */
@Stable
class GuideRuntime(private val store: GuideProgressStore) {
    val targets = GuideTargets()
    private var controller: GuideController? = null
    private var generation = 0L
    // A fresh attempt has its own screen state and (for Spotify) durable review.
    var attemptId by mutableStateOf<String?>(null)
        private set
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
        attemptId = java.util.UUID.randomUUID().toString().replace("-", "")
        controller = GuideController(definition).also { it.start(facts) }
        publish()
    }

    fun resume(definition: GuideDefinition, facts: Set<String> = emptySet()): Boolean {
        val saved = store.load(definition) ?: return false
        if (saved.status != GuideStatus.PAUSED) return false
        val savedAttempt = store.loadAttemptId(definition.id)
        // Older pre-submit guides used the ordinary draft. Never guess that
        // the existing user draft belongs to that tutorial.
        if (savedAttempt == null && definition.id in setOf(SpotifyGuide.ID, PodcastGuide.ID) &&
            saved.stepId !in setOf("processing", "open", "write", "verify", "finish")) {
            start(definition, facts)
            return true
        }
        pause()
        attemptId = savedAttempt ?: java.util.UUID.randomUUID().toString().replace("-", "")
        trackedJobId = store.loadJobId(definition.id)
        trackedPlaylistId = store.loadPlaylistId(definition.id)
        controller = GuideController(definition).also {
            if (!it.restore(saved)) return false
            it.resume(facts)
        }
        publish()
        return true
    }

    /** After a restart, a missing isolated review must not strand the guide
     * on a review-only target. Re-select metadata in the same isolated attempt. */
    fun recoverMissingSpotifyDraft(expectedAttempt: String): Boolean {
        if (attemptId != expectedAttempt || progress?.guideId != SpotifyGuide.ID ||
            progress?.status != GuideStatus.ACTIVE ||
            step?.id !in setOf("review", "seal", "return", "audio", "submit")) return false
        controller = GuideController(SpotifyGuide.entry.definition).also {
            check(it.restore(GuideProgress(SpotifyGuide.ID, SpotifyGuide.entry.definition.version,
                "choose", GuideStatus.PAUSED)))
            it.resume()
        }
        publish()
        return true
    }

    fun savedProgress(entries: List<GuideMenuEntry>): Map<String, GuideProgress> =
        entries.mapNotNull { entry ->
            val definition = entry.definition
            store.load(definition)?.let { definition.id to it }
        }.toMap()

    val positionLabel: String
        get() {
            val definition = GuideCatalog.entries.firstOrNull { it.definition.id == progress?.guideId }?.definition
                ?: return "CardLAB guide"
            val index = definition.steps.indexOfFirst { it.id == step?.id }
            return if (index >= 0) "Step ${index + 1} of ${definition.steps.size}" else "CardLAB guide"
        }

    fun ownsAttempt(guideId: String, expectedAttempt: String?): Boolean =
        expectedAttempt != null && attemptId == expectedAttempt &&
            progress?.guideId == guideId && progress?.status == GuideStatus.ACTIVE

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
        val current = step ?: return
        val guideId = progress?.guideId
        if (controller?.skipOptional(facts) != true) return
        // Skipping an optional handover also skips its dependent follow-up.
        val dependent = when {
            guideId == SpotifyGuide.ID && current.id == "seal" -> "return"
            guideId in setOf(SpotifyGuide.ID, PodcastGuide.ID) && current.id == "write" -> "verify"
            guideId == StudioGuide.ID && current.id == "canva" -> "refresh"
            else -> null
        }
        if (dependent != null && controller?.currentStep?.id == dependent) {
            controller?.skipOptional(facts)
        }
        publish()
    }

    fun pause() {
        controller?.pause()
        publish()
    }

    fun exit() {
        progress?.let { store.clear(it.guideId) }
        controller?.exit()
        controller = null
        attemptId = null
        trackedPlaylistId = null
        trackedJobId = null
        publish()
    }

    private fun publish() {
        generation++
        progress = controller?.progress
        step = controller?.currentStep
        progress?.let { store.save(it, trackedJobId, trackedPlaylistId, attemptId) }
    }
}

val LocalGuideRuntime = staticCompositionLocalOf<GuideRuntime?> { null }

@Composable
fun GuideHost(runtime: GuideRuntime, positionLabel: String = runtime.positionLabel, facts: () -> Set<String> = { emptySet() },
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
