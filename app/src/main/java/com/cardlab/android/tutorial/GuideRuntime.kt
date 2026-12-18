package com.cardlab.android.tutorial

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cardlab.android.Butter
import com.cardlab.android.Ink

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
    private var audioReady by mutableStateOf(false)
    private var jobPresentation by mutableStateOf<GuideStep?>(null)
    var minimised by mutableStateOf(false)
        private set

    fun minimise() { if (progress?.status == GuideStatus.ACTIVE) minimised = true }
    fun expand() { minimised = false }

    var progress by mutableStateOf<GuideProgress?>(null)
        private set
    var step by mutableStateOf<GuideStep?>(null)
        private set

    /** UI prompts adapt to the live workflow, without changing the stored step or its event. */
    val presentationStep: GuideStep?
        get() {
            val current = step ?: return null
            return when {
                progress?.guideId == SpotifyGuide.ID && current.id == "seal" && audioReady ->
                    current.copy(kind = GuideStepKind.WAIT, target = null,
                        instruction = "Your chosen tracks already have audio. Skip Seal and its return instruction; the audio readiness check is next.")
                progress?.guideId == SpotifyGuide.ID && current.id == "audio" && audioReady ->
                    current.copy(kind = GuideStepKind.INFORMATION, target = null,
                        instruction = "Your approved tracks have audio and unwanted tracks are skipped. No further refresh is needed. Continue to review and create your playlist.")
                current.id == "processing" -> jobPresentation ?: current
                else -> current
            }
        }

    fun updateAudioReady(expectedAttempt: String?, ready: Boolean) {
        if (ownsAttempt(SpotifyGuide.ID, expectedAttempt)) audioReady = ready
    }

    fun confirmAudioReady(): Boolean {
        if (!audioReady || progress?.guideId != SpotifyGuide.ID || step?.id != "audio") return false
        return ticket()?.let { accept(it, "audio.ready") } == true
    }

    fun updateJobPresentation(jobId: String, prompt: GuideStep?) {
        if (jobId == trackedJobId && progress?.status == GuideStatus.ACTIVE && step?.id == "processing") {
            jobPresentation = prompt?.takeIf { it.id == "processing" && it.completionEvent == "job.verified" }
        }
    }

    var trackedPlaylistId by mutableStateOf<String?>(null)
        private set

    fun acceptPlaylist(ticket: Ticket, playlistId: String): Boolean {
        if (playlistId.isBlank() || ticket.generation != generation) return false
        if (controller?.acceptEvent(ticket.stepId, "playlist.opened") != true) return false
        trackedPlaylistId = playlistId
        publish()
        return true
    }

    data class Ticket internal constructor(val generation: Long, val stepId: String, internal val submissionCatchUp: Boolean = false)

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
        audioReady = false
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

    /** Explicit submission from the guide's own draft is valid even if the user
     * worked ahead while the guide was minimised. Do not advance on button taps:
     * only the successful submission result may catch up the earlier prompts. */
    fun submissionTicket(guideId: String, expectedAttempt: String?): Ticket? {
        if (!ownsAttempt(guideId, expectedAttempt)) return null
        val current = step ?: return null
        val allowed = when (guideId) {
            SpotifyGuide.ID -> setOf("review", "seal", "return", "audio", "submit")
            PodcastGuide.ID -> setOf("mode", "submit")
            else -> emptySet()
        }
        if (current.id !in allowed) return null
        return Ticket(generation, current.id, submissionCatchUp = true)
    }

    fun acceptSubmission(ticket: Ticket, jobId: String): Boolean {
        if (jobId.isBlank() || ticket.generation != generation || ticket.stepId != step?.id ||
            progress?.status != GuideStatus.ACTIVE) return false
        val currentController = controller ?: return false
        if (ticket.submissionCatchUp) {
            val guideId = progress?.guideId
            // Only deterministic, same-attempt checkpoints before submission.
            if (guideId == SpotifyGuide.ID) {
                if (currentController.currentStep?.id == "review") currentController.acceptEvent("review", "review.confirmed")
                if (currentController.currentStep?.id == "seal") currentController.skipOptional()
                if (currentController.currentStep?.id == "return") currentController.skipOptional()
                if (currentController.currentStep?.id == "audio") currentController.acceptEvent("audio", "audio.ready")
            } else if (guideId == PodcastGuide.ID && currentController.currentStep?.id == "mode") {
                currentController.acceptEvent("mode", "podcast.selection.reviewed")
            }
        }
        if (currentController.acceptEvent("submit", "job.submitted") != true) return false
        trackedJobId = jobId
        publish()
        return true
    }

    /** A confirmed direct handover into Seal can occur while reviewing a track. */
    fun acceptSealHandoff(ticket: Ticket, expectedAttempt: String?): Boolean {
        if (!ownsAttempt(SpotifyGuide.ID, expectedAttempt) ||
            ticket.generation != generation || ticket.stepId != step?.id ||
            ticket.stepId !in setOf("review", "seal")) return false
        val currentController = controller ?: return false
        if (ticket.stepId == "review" && !currentController.acceptEvent("review", "review.confirmed")) return false
        if (!currentController.acceptEvent("seal", "seal.opened")) return false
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
        minimised = false
        audioReady = false
        jobPresentation = null
        controller?.pause()
        publish()
    }

    fun exit() {
        minimised = false
        audioReady = false
        jobPresentation = null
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
        Box(Modifier.fillMaxSize()) {
            content()
            val step = runtime.step
            val active = runtime.progress?.status == GuideStatus.ACTIVE
            // Minimising removes the spotlight but keeps event tracking active.
            var earlierIndex by remember(runtime.attemptId, step?.id, active) { mutableStateOf<Int?>(null) }
            if (step != null && active) {
                val steps = GuideCatalog.entries.firstOrNull { it.definition.id == runtime.progress?.guideId }
                    ?.definition?.steps.orEmpty()
                val currentIndex = steps.indexOfFirst { it.id == step.id }
                val shownIndex = earlierIndex ?: currentIndex
                val earlier = earlierIndex != null && shownIndex in steps.indices && shownIndex < currentIndex
                if (runtime.minimised) {
                    Box(Modifier.matchParentSize().safeDrawingPadding().imePadding()) {
                        SmallFloatingActionButton(onClick = { runtime.expand(); earlierIndex = null },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 84.dp)
                                .semantics { contentDescription = "Expand guide" },
                            containerColor = Butter, contentColor = Ink) {
                            Text("?", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                } else {
                    // Previous instructions are read-only; never rewind writes, jobs or imported content.
                    val shown = if (earlier) steps[shownIndex].copy(kind = GuideStepKind.INFORMATION,
                        target = null, optional = false) else runtime.presentationStep ?: step
                    GuideOverlay(shown, if (earlier) "Step ${shownIndex + 1} of ${steps.size}" else positionLabel,
                        runtime.targets,
                        onPause = runtime::minimise, onExit = runtime::exit,
                        onSkip = { runtime.skip(facts()) },
                        onContinue = {
                            if (earlier) earlierIndex = (shownIndex + 1).takeIf { it < currentIndex }
                            else if (step.id == "audio" && runtime.progress?.guideId == SpotifyGuide.ID) {
                                runtime.confirmAudioReady()
                            } else if (step.kind == GuideStepKind.INFORMATION) {
                                runtime.ticket()?.let { runtime.accept(it, step.completionEvent, facts()) }
                            }
                        },
                        onBack = if (shownIndex > 0) ({ earlierIndex = shownIndex - 1 }) else null,
                        reviewingEarlier = earlier)
                }
            }
        }
    }
}
