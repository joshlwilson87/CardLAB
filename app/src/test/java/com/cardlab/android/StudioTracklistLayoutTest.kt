package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class StudioTracklistLayoutTest {
    private val metrics = object : StudioTracklistLayout.Metrics {
        override fun width(text: String, sizePt: Double) = text.codePointCount(0, text.length) * sizePt * .55
        override fun lineHeight(sizePt: Double) = sizePt * 1.2
    }
    @Test fun singleLineTruncatesWithoutDroppingTracks() {
        val titles = listOf("Short", "Very long title ".repeat(30), "Another song")
        val layout = StudioTracklistLayout.fit(titles, null, metrics, singleLine = true)!!
        assertEquals(6, layout.lines.size)
        assertEquals("Short", layout.lines[1].text)
        assertTrue(layout.lines[3].text.endsWith("…"))
        assertEquals("Another song", layout.lines[5].text)
        assertEquals(3, titles.size)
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
                if (layout == null) {
                    assertNotEquals("Auto must fit $count sample tracks", StudioTracklistLayout.Orientation.AUTO, orientation)
                    continue
                }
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
    @Test fun headerYieldsBeforeTrackTypeShrinks() {
        val tracks = List(24) { "Song ${it + 1}" }
        val noHeader = StudioTracklistLayout.fit(tracks, null, metrics)!!
        val withHeader = StudioTracklistLayout.fit(tracks, "A long heading ".repeat(40), metrics)!!
        assertEquals(noHeader.fontPt, withHeader.fontPt, .001)
        assertEquals(0.0, withHeader.headerPt, .001)
    }

    @Test fun smallPrintWarnsRatherThanDroppingTitles() {
        val dense = StudioTracklistLayout.fit(List(66) { "Tune ${it + 1}" }, null, metrics)!!
        assertTrue(dense.readabilityWarning)
        assertTrue(dense.fontPt >= 6.0)
        assertEquals(66, dense.lines.count { it.text.matches(Regex("[0-9]+[.]")) })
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
