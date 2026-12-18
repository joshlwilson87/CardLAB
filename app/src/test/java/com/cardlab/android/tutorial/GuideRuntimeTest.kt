package com.cardlab.android.tutorial

import android.content.Context
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class GuideRuntimeTest {
    private lateinit var store: GuideProgressStore
    @Before fun setup() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("guided_tutorials", Context.MODE_PRIVATE).edit().clear().commit()
        store = GuideProgressStore(context)
    }

    @Test fun skippedSealDoesNotRequireReturn() {
        val runtime = GuideRuntime(store)
        runtime.start(SpotifyGuide.entry.definition, setOf("yoto.ready", "spotify.ready"))
        assertEquals("start", runtime.step?.id)
        assertTrue(runtime.accept(requireNotNull(runtime.ticket()), "creation.opened", setOf("yoto.ready", "spotify.ready")))
        assertEquals("choose", runtime.step?.id)
        assertTrue(runtime.accept(requireNotNull(runtime.ticket()), "review.ready"))
        assertTrue(runtime.accept(requireNotNull(runtime.ticket()), "review.confirmed"))
        assertEquals("seal", runtime.step?.id)
        runtime.updateAudioReady(runtime.attemptId, true)
        runtime.skip()
        assertEquals("audio", runtime.step?.id)
        assertEquals(GuideStepKind.INFORMATION, runtime.presentationStep?.kind)
        assertTrue(runtime.confirmAudioReady())
        assertEquals("submit", runtime.step?.id)
    }

    @Test fun minimisingKeepsEventsActiveAndExpandingDoesNotRewind() {
        val runtime = GuideRuntime(store)
        runtime.start(SpotifyGuide.entry.definition, setOf("yoto.ready", "spotify.ready"))
        val ticket = requireNotNull(runtime.ticket())
        runtime.minimise()
        assertTrue(runtime.minimised)
        assertTrue(runtime.accept(ticket, "creation.opened", setOf("yoto.ready", "spotify.ready")))
        assertEquals("choose", runtime.step?.id)
        runtime.expand()
        assertFalse(runtime.minimised)
        assertEquals("choose", runtime.step?.id)
    }

    @Test fun skippedCanvaDoesNotRequireRefresh() {
        val runtime = GuideRuntime(store)
        runtime.start(StudioGuide.entry.definition)
        assertTrue(runtime.accept(requireNotNull(runtime.ticket()), "studio.editor.ready"))
        runtime.skip()
        assertEquals("rear", runtime.step?.id)
    }

    @Test fun jobAndPlaylistIdentitySurviveResume() {
        val definition = SpotifyGuide.entry.definition
        val runtime = GuideRuntime(store)
        runtime.start(definition, setOf("yoto.ready", "spotify.ready"))
        assertEquals("start", runtime.step?.id)
        assertTrue(runtime.accept(requireNotNull(runtime.ticket()), "creation.opened", setOf("yoto.ready", "spotify.ready")))
        assertEquals("choose", runtime.step?.id)
        assertTrue(runtime.accept(requireNotNull(runtime.ticket()), "review.ready"))
        assertTrue(runtime.accept(requireNotNull(runtime.ticket()), "review.confirmed", setOf("audio.ready")))
        runtime.skip()
        assertFalse(runtime.confirmAudioReady())
        runtime.updateAudioReady(runtime.attemptId, true)
        assertTrue(runtime.confirmAudioReady())
        assertTrue(runtime.acceptSubmission(requireNotNull(runtime.ticket()), "job-1"))
        val resumed = GuideRuntime(store)
        assertTrue(resumed.resume(definition))
        assertEquals("job-1", resumed.trackedJobId)
        assertTrue(resumed.accept(requireNotNull(resumed.ticket()), "job.verified"))
        assertTrue(resumed.acceptPlaylist(requireNotNull(resumed.ticket()), "playlist-1"))
        val restored = GuideRuntime(store)
        assertTrue(restored.resume(definition))
        assertEquals("playlist-1", restored.trackedPlaylistId)
        restored.skip()
        assertEquals("finish", restored.step?.id)
    }

    @Test fun oldTicketCannotAdvanceAfterPause() {
        val runtime = GuideRuntime(store)
        val definition = StudioGuide.entry.definition
        runtime.start(definition)
        val ticket = requireNotNull(runtime.ticket())
        runtime.pause()
        assertTrue(runtime.resume(definition))
        assertFalse(runtime.accept(ticket, "studio.editor.ready"))
        assertEquals("select", runtime.step?.id)
    }
    @Test fun freshAttemptsDifferButPausedAttemptSurvivesRecreation() {
        val definition = SpotifyGuide.entry.definition
        val runtime = GuideRuntime(store)
        runtime.start(definition)
        val first = requireNotNull(runtime.attemptId)
        assertTrue(first.matches(Regex("[a-f0-9]{32}")))
        assertTrue(runtime.ownsAttempt(definition.id, first))
        assertFalse(runtime.ownsAttempt(definition.id, null))
        runtime.pause()
        assertFalse(runtime.ownsAttempt(definition.id, first))
        val resumed = GuideRuntime(store)
        assertTrue(resumed.resume(definition))
        assertEquals(first, resumed.attemptId)
        resumed.start(definition)
        assertNotEquals(first, resumed.attemptId)
    }

    @Test fun legacyMidReviewProgressDoesNotAdoptOrdinaryDraft() {
        val definition = SpotifyGuide.entry.definition
        store.save(GuideProgress(definition.id, definition.version, "review", GuideStatus.PAUSED))
        val runtime = GuideRuntime(store)
        assertTrue(runtime.resume(definition, setOf("yoto.ready", "spotify.ready")))
        assertEquals("start", runtime.step?.id)
        assertNotNull(runtime.attemptId)
    }

    @Test fun missingGuidedDraftRewindsOnlyItsOwnActiveAttempt() {
        val runtime = GuideRuntime(store)
        runtime.start(SpotifyGuide.entry.definition, setOf("yoto.ready", "spotify.ready"))
        assertEquals("start", runtime.step?.id)
        assertTrue(runtime.accept(requireNotNull(runtime.ticket()), "creation.opened", setOf("yoto.ready", "spotify.ready")))
        assertEquals("choose", runtime.step?.id)
        assertTrue(runtime.accept(requireNotNull(runtime.ticket()), "review.ready"))
        val oldTicket = requireNotNull(runtime.ticket())
        val attempt = requireNotNull(runtime.attemptId)
        assertFalse(runtime.recoverMissingSpotifyDraft("0".repeat(32)))
        assertEquals("review", runtime.step?.id)
        assertTrue(runtime.recoverMissingSpotifyDraft(attempt))
        assertEquals("choose", runtime.step?.id)
        assertEquals(attempt, runtime.attemptId)
        assertFalse(runtime.accept(oldTicket, "review.confirmed"))
    }
    private fun startSpotifyReview(runtime: GuideRuntime): String {
        runtime.start(SpotifyGuide.entry.definition)
        assertTrue(runtime.accept(requireNotNull(runtime.ticket()), "creation.opened", setOf("yoto.ready", "spotify.ready")))
        assertTrue(runtime.accept(requireNotNull(runtime.ticket()), "review.ready"))
        return requireNotNull(runtime.attemptId)
    }

    @Test fun actualSubmissionFromMinimisedReviewCatchesUpToItsOwnJob() {
        val runtime = GuideRuntime(store)
        val attempt = startSpotifyReview(runtime)
        runtime.minimise()
        assertNull(runtime.submissionTicket(SpotifyGuide.ID, "0".repeat(32)))
        val ticket = requireNotNull(runtime.submissionTicket(SpotifyGuide.ID, attempt))
        assertEquals("review", runtime.step?.id)
        assertFalse(runtime.acceptSubmission(ticket, ""))
        assertTrue(runtime.acceptSubmission(ticket, "new-job"))
        assertEquals("processing", runtime.step?.id)
        assertEquals("new-job", runtime.trackedJobId)
    }

    @Test fun staleSubmissionCannotAttachJobToNewAttempt() {
        val runtime = GuideRuntime(store)
        val attempt = startSpotifyReview(runtime)
        val ticket = requireNotNull(runtime.submissionTicket(SpotifyGuide.ID, attempt))
        startSpotifyReview(runtime)
        assertFalse(runtime.acceptSubmission(ticket, "old-job"))
        assertNull(runtime.trackedJobId)
        assertEquals("review", runtime.step?.id)
    }

    @Test fun directSealHandoffWhileReviewingAdvancesToReturnOnly() {
        val runtime = GuideRuntime(store)
        val attempt = startSpotifyReview(runtime)
        val ticket = requireNotNull(runtime.ticket())
        assertFalse(runtime.acceptSealHandoff(ticket, "0".repeat(32)))
        assertTrue(runtime.acceptSealHandoff(ticket, attempt))
        assertEquals("return", runtime.step?.id)
        assertFalse(runtime.acceptSealHandoff(ticket, attempt))
    }
}
