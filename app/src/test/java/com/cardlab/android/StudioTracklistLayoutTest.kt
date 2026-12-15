package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class StudioTracklistLayoutTest {
    private val metrics = object : StudioTracklistLayout.Metrics {
        override fun width(text: String, sizePt: Double) = text.codePointCount(0, text.length) * sizePt * .55
        override fun lineHeight(sizePt: Double) = sizePt * 1.2
    }
    @Test fun fitsTenTracksAtReadableSize() {
        val layout = StudioTracklistLayout.fit(List(10) { "Song title ${it+1}" }, null, metrics)!!
        assertTrue(layout.fontPt >= 8)
        assertEquals(0.0, layout.headerPt, 0.0)
    }
    @Test fun allTracksStayWithinPhysicalMargins() {
        for (count in listOf(10, 16, 24, 32, 40)) {
            for (orientation in StudioTracklistLayout.Orientation.values()) {
                val layout = StudioTracklistLayout.fit(List(count) { "Track title ${it+1}" }, "Playlist", metrics, orientation)
                    ?: continue
                val margin = 2 * 72.0 / 25.4
                assertEquals(count, layout.lines.count { it.text.matches(Regex("[0-9]+[.]")) })
                assertEquals((1..count).map { "$it." }, layout.lines.filter { it.text.matches(Regex("[0-9]+[.]")) }.map { it.text })
                for (line in layout.lines) {
                    assertTrue(line.x >= margin - .001)
                    assertTrue(line.top >= margin - .001)
                    assertTrue(line.x + metrics.width(line.text,line.sizePt) <= layout.widthPt - margin + .001)
                    assertTrue(line.top + metrics.lineHeight(line.sizePt) <= layout.heightPt - margin + .001)
                }
            }
        }
    }
    @Test fun overflowNeverSilentlyDropsTracks() {
        assertNull(StudioTracklistLayout.fit(List(1000) { "Very long song title" }, null, metrics))
    }
    @Test fun emptyPlaylistReturnsNoLayout() {
        assertNull(StudioTracklistLayout.fit(emptyList(), null, metrics))
    }
    @Test fun landscapeUsesRotatedPhysicalDimensions() {
        val layout = StudioTracklistLayout.fit(listOf("Song"), null, metrics, StudioTracklistLayout.Orientation.LANDSCAPE)!!
        assertTrue(layout.landscape)
        assertEquals(84 * 72.0 / 25.4, layout.widthPt, .001)
        assertEquals(52.4 * 72.0 / 25.4, layout.heightPt, .001)
    }
}
