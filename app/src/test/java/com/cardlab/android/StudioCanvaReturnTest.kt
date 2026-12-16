package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class StudioCanvaReturnTest {
    private val card = StudioDesign(id = "project", title = "Example")
        .linkCanva(false, "front", null).linkCanva(true, "rear", null)
    private val pending = StudioCanvaReturn("return", "secret", card.id, true, "rear", "profile", 100)
    private val ready = CanvaGateway.ReturnStatus(true, card.id, true, "rear")

    @Test fun processRecreationRetainsOnlyTheTargetedFace() {
        val restored = StudioCanvaReturn.decode(pending.encode())
        assertEquals(pending, restored)
        assertTrue(restored.matches(card, true))
        assertFalse(restored.matches(card, false))
        assertFalse(restored.matches(card.copy(id = "another"), true))
        assertFalse(restored.matches(card.linkCanva(true, "replacement", null), true))
        assertFalse(restored.matches(card.linkCanva(true, null, null), true))
    }

    @Test fun staleWrongSessionAndPendingReturnsCannotPromptImport() {
        assertTrue(pending.isCurrent("profile", 99))
        assertFalse(pending.isCurrent("profile", 100))
        assertFalse(pending.isCurrent("old-profile", 99))
        assertTrue(pending.accepts(ready))
        assertFalse(pending.accepts(ready.copy(ready = false)))
        assertFalse(pending.accepts(ready.copy(back = false)))
        assertFalse(pending.accepts(ready.copy(projectId = "another")))
        assertFalse(pending.accepts(ready.copy(designId = "other")))
    }
}
