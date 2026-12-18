package com.cardlab.android

import com.cardlab.android.tutorial.GuideStepKind
import com.cardlab.android.tutorial.SpotifyGuide
import org.junit.Assert.*
import org.junit.Test

class ProcessingGuidePromptTest {
    private val step = SpotifyGuide.entry.definition.steps.first { it.id == "processing" }
    private fun job(phase: PlaylistJobPhase, retry: Boolean = false, reconcile: Boolean = false) =
        PlaylistJobUi("job", "Test playlist", phase, 0, 1, canRetry = retry, canReconcile = reconcile)

    @Test fun queuedJobRequiresStart() {
        val prompt = processingGuidePrompt(step, job(PlaylistJobPhase.QUEUED, retry = true))
        assertEquals(GuideStepKind.ACTION, prompt.kind)
        assertEquals(SpotifyGuide.PROCESS, prompt.target)
        assertTrue(prompt.instruction.contains("Start processing"))
        assertEquals("job.verified", prompt.completionEvent)
    }

    @Test fun runningJobWaitsAndFailedJobCanResume() {
        val running = processingGuidePrompt(step, job(PlaylistJobPhase.UPLOADING))
        assertEquals(GuideStepKind.WAIT, running.kind)
        assertNull(running.target)
        assertTrue(processingGuidePrompt(step, job(PlaylistJobPhase.FAILED, retry = true)).instruction.contains("Resume processing"))
        assertTrue(processingGuidePrompt(step, job(PlaylistJobPhase.FAILED, reconcile = true)).instruction.contains("Check for saved playlist"))
    }
}
