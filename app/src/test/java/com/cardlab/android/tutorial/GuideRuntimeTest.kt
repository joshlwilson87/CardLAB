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
        assertTrue(runtime.accept(requireNotNull(runtime.ticket()), "review.ready"))
        assertTrue(runtime.accept(requireNotNull(runtime.ticket()), "review.confirmed"))
        assertEquals("seal", runtime.step?.id)
        runtime.skip()
        assertEquals("audio", runtime.step?.id)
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
        assertTrue(runtime.accept(requireNotNull(runtime.ticket()), "review.ready"))
        assertTrue(runtime.accept(requireNotNull(runtime.ticket()), "review.confirmed", setOf("audio.ready")))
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
}
