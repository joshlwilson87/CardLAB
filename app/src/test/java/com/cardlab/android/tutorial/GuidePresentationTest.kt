package com.cardlab.android.tutorial

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.*
import org.junit.Test

class GuidePresentationTest {
    private fun place(target: Rect?, touch: Boolean = true, height: Float = 800f,
                      readable: Float = 156f) =
        guidePlacement(height, target, touch, 16f, readable, 66f)

    @Test fun clippedTargetsUseSafeViewportCoordinates() {
        assertEquals(Rect(0f, 10f, 50f, 100f),
            visibleGuideTarget(Rect(-20f, 10f, 50f, 120f), Size(100f, 100f)))
        assertNull(visibleGuideTarget(Rect(10f, 120f, 30f, 150f), Size(100f, 100f)))
        assertNull(visibleGuideTarget(Rect(Float.NaN, 10f, 50f, 90f), Size(100f, 100f)))
        assertNull(visibleGuideTarget(Rect(0f, 0f, 50f, 50f), Size.Zero))
    }

    @Test fun lowActionPlacesFloatingInstructionAndPointerAbove() {
        val target = Rect(80f, 680f, 280f, 730f)
        val p = place(target)
        assertEquals(GuideSide.ABOVE, p.cueSide)
        assertTrue(p.floating)
        assertTrue(p.alignBottom)
        assertEquals(66f, target.top - p.bottom, .01f)
    }

    @Test fun highActionPlacesFloatingInstructionAndPointerBelow() {
        val target = Rect(80f, 40f, 280f, 90f)
        val p = place(target)
        assertEquals(GuideSide.BELOW, p.cueSide)
        assertTrue(p.floating)
        assertFalse(p.alignBottom)
        assertEquals(66f, p.top - target.bottom, .01f)
    }

    @Test fun informationLeavesWorkAreaAndDoesNotRequestTap() {
        val target = Rect(20f, 20f, 340f, 60f)
        val p = place(target, touch = false)
        assertNull(p.cueSide)
        assertTrue(p.alignBottom)
        assertEquals(784f, p.bottom, .01f)
        assertTrue(p.top > target.bottom)
    }

    @Test fun constrainedViewportKeepsCalloutInBoundsAndDropsPointer() {
        val target = Rect(10f, 136f, 330f, 190f)
        val p = place(target, height = 320f, readable = 250f)
        assertNull(p.cueSide)
        assertFalse(p.floating)
        assertTrue(p.top >= 0f && p.bottom <= 320f)
        assertTrue(p.bottom <= target.top || p.top >= target.bottom)
    }

    @Test fun missingAndNearlyFullTargetsUseReachableDock() {
        val absent = place(null, height = 320f)
        assertFalse(absent.floating)
        assertTrue(absent.alignBottom)
        assertNull(absent.cueSide)
        val full = place(Rect(0f, 0f, 360f, 310f), height = 320f)
        assertFalse(full.floating)
        assertNull(full.cueSide)
        assertTrue(full.top >= 0f && full.bottom <= 320f && full.height > 0f)
    }

    @Test fun zeroViewportProducesValidEmptySlot() {
        val p = place(null, height = 0f)
        assertEquals(0f, p.height, .01f)
    }
}
