package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class StudioImageFrameTest {
    @Test fun physicalImageFramesPreserveProportionsOnDifferentCardSizes() {
        val cards = listOf(CardDimensions(), CardDimensions(width = 90.0, height = 55.0), CardDimensions(width = 55.0, height = 55.0))
        for (card in cards) for (aspect in listOf(1.0, .3, 3.2, .0001, 10000.0)) {
            val (width, height) = StudioGeometry.imageFrame(card, aspect)
            assertTrue(width > 0f && height > 0f && width <= .8f && height <= .8f)
            assertEquals(aspect, width * card.printWidth / (height * card.printHeight), aspect * 0.00001)
            for (factor in listOf(.0001f, .5f, 1f, 5f, 1000f)) {
                val (w, h) = StudioGeometry.scaleFrame(width, height, factor)
                assertEquals(width / height, w / h, width / height * 0.00001f)
                assertTrue(maxOf(w, h) <= 3.00001f)
            }
        }
    }

    @Test fun refitUsesExistingFrameBounds() {
        val (width, height) = StudioGeometry.imageFrame(CardDimensions(), 1.0, .25f, .42f)
        assertTrue(width <= .25f && height <= .42f)
        val card = CardDimensions()
        assertEquals(1.0, width * card.printWidth / (height * card.printHeight), 0.00001)
    }
}
