package com.cardlab.android.tutorial

import org.junit.Assert.*
import org.junit.Test

class GuideControllerTest {
    private val definition = GuideDefinition("music", 1, listOf(
        GuideStep("connect", "Connect account", GuideStepKind.ACTION, "connect", "connected", skipWhenFact = "connected"),
        GuideStep("import", "Import playlist", GuideStepKind.INPUT, "link", "imported"),
        GuideStep("art", "Add artwork", GuideStepKind.ACTION, "art", "saved", optional = true),
        GuideStep("write", "Present card", GuideStepKind.WAIT, completionEvent = "verified")
    ))

    @Test fun inactiveUntilExplicitStart() {
        val controller = GuideController(definition)
        assertNull(controller.progress)
        assertFalse(controller.acceptEvent("connect", "connected"))
    }

    @Test fun skipsSatisfiedPrerequisiteAndRequiresSuccess() {
        val controller = GuideController(definition)
        controller.start(setOf("connected"))
        assertEquals("import", controller.currentStep?.id)
        assertFalse(controller.acceptEvent("import", "clicked"))
        assertFalse(controller.acceptEvent("connect", "imported"))
        assertFalse(controller.skipOptional())
        assertTrue(controller.acceptEvent("import", "imported"))
        assertTrue(controller.skipOptional())
        assertEquals("write", controller.currentStep?.id)
        assertTrue(controller.acceptEvent("write", "verified"))
        assertEquals(GuideStatus.COMPLETED, controller.progress?.status)
        assertNull(controller.currentStep)
    }

    @Test fun restoreRequiresExplicitResume() {
        val controller = GuideController(definition)
        controller.start()
        val restored = GuideController(definition)
        assertTrue(restored.restore(requireNotNull(controller.progress)))
        assertEquals(GuideStatus.PAUSED, restored.progress?.status)
        assertFalse(restored.acceptEvent("connect", "connected"))
        restored.resume(setOf("connected"))
        assertEquals("import", restored.currentStep?.id)
    }

    @Test fun rejectsIncompatibleProgress() {
        val controller = GuideController(definition)
        assertFalse(controller.restore(GuideProgress("music", 2, "connect", GuideStatus.ACTIVE)))
        assertFalse(controller.restore(GuideProgress("music", 1, "missing", GuideStatus.ACTIVE)))
        assertNull(controller.progress)
    }

    @Test fun pauseExitAndReplay() {
        val controller = GuideController(definition)
        controller.start()
        controller.pause()
        assertFalse(controller.acceptEvent("connect", "connected"))
        controller.resume()
        assertTrue(controller.acceptEvent("connect", "connected"))
        controller.exit()
        assertNull(controller.progress)
        controller.start()
        assertEquals("connect", controller.currentStep?.id)
    }
}
