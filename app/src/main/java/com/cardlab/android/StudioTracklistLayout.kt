package com.cardlab.android

/**
 * Physical layout planner. All coordinates and font sizes are PDF points.
 * The caller supplies metrics from the actual rendering typeface.
 * No Android dependencies; never alters the source playlist.
 */
object StudioTracklistLayout {
    private const val PT_PER_MM = 72.0 / 25.4

    interface Metrics {
        fun width(text: String, sizePt: Double): Double
        /** Full line box including ascent, descent and any required leading. */
        fun lineHeight(sizePt: Double): Double
    }

    enum class Orientation { AUTO, PORTRAIT, LANDSCAPE }
    data class Line(val text: String, val x: Double, val top: Double, val sizePt: Double)
    data class Layout(val landscape: Boolean, val columns: Int, val fontPt: Double,
        val headerPt: Double, val widthPt: Double, val heightPt: Double,
        val lines: List<Line>) {
        val readabilityWarning: Boolean get() = fontPt < 8.0
    }

    /**
     * Returns null if the entire list cannot fit at 6 pt.
     * Lines are in reading order, down columns then across.
     * Coordinates use top-left of trimmed label, before rotation.
     */
    fun fit(titles: List<String>, header: String?, metrics: Metrics,
        orientation: Orientation = Orientation.AUTO,
        trimWidthMm: Double = 52.4, trimHeightMm: Double = 84.0,
        insetMm: Double = 2.0): Layout? {
        require(trimWidthMm.isFinite() && trimHeightMm.isFinite() && insetMm.isFinite())
        require(insetMm >= 0 && trimWidthMm > 2 * insetMm && trimHeightMm > 2 * insetMm)
        if (titles.isEmpty()) return null
        val tracks = titles.mapIndexed { index, title ->
            title.trim().replace(Regex("\\s+"), " ").ifEmpty { "Track ${index + 1}" }
        }
        val heading = header?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() }
        val margin = insetMm * PT_PER_MM
        val gutter = 2.0 * PT_PER_MM
        val directions = when (orientation) {
            Orientation.AUTO -> listOf(false, true)
            Orientation.PORTRAIT -> listOf(false)
            Orientation.LANDSCAPE -> listOf(true)
        }
        // Maximize track size; at equal size retain a heading, prefer fewer columns,
        // portrait, and generous spacing.
        for (halfPoint in 24 downTo 12) {
            val size = halfPoint / 2.0
            for (headingSize in if (heading == null) listOf(0.0) else listOf(12.0, 8.0, 0.0)) {
                for (columns in 1..minOf(3, tracks.size)) for (landscape in directions) {
                    val w = (if (landscape) trimHeightMm else trimWidthMm) * PT_PER_MM
                    val h = (if (landscape) trimWidthMm else trimHeightMm) * PT_PER_MM
                    val cw = (w - 2 * margin - (columns - 1) * gutter) / columns
                    if (cw <= 0) continue
                    val headingLines = if (headingSize > 0) wrap(heading!!, w - 2 * margin, headingSize, metrics) ?: continue else emptyList()
                    val headerHeight = if (headingLines.isEmpty()) 0.0 else headingLines.size * metrics.lineHeight(headingSize) + 3.0
                    val availableHeight = h - 2 * margin - headerHeight
                    val lh = metrics.lineHeight(size)
                    if (!lh.isFinite() || lh <= 0 || availableHeight <= 0) continue
                    val indent = metrics.width("${tracks.size}. ", size)
                    if (!indent.isFinite() || cw <= indent) continue
                    val wrapped = tracks.map { wrap(it, cw - indent, size, metrics) }
                    if (wrapped.any { it == null }) continue
                    val rows = wrapped.filterNotNull()
                    for (spacing in listOf(size * .4, size * .2, 0.0)) {
                        // Partition into contiguous columns greedily, respecting
                        // full wrapped-track height. Never split a track across columns.
                        val groups = mutableListOf<MutableList<Int>>()
                        var used = 0.0
                        for (i in rows.indices) {
                            val height = rows[i].size * lh
                            if (height > availableHeight) { groups.clear(); break }
                            if (groups.isEmpty() || used + spacing + height > availableHeight) {
                                groups.add(mutableListOf())
                                used = 0.0
                            }
                            if (groups.size > columns) break
                            if (groups.last().isNotEmpty()) used += spacing
                            groups.last().add(i)
                            used += height
                        }
                        if (groups.size > columns || groups.sumOf { it.size } != tracks.size) continue
                        val lines = mutableListOf<Line>()
                        headingLines.forEachIndexed { i, line ->
                            lines.add(Line(line, margin, margin + i * metrics.lineHeight(headingSize), headingSize))
                        }
                        groups.forEachIndexed { col, group ->
                            val x = margin + col * (cw + gutter)
                            var y = margin + headerHeight
                            group.forEach { i ->
                                lines.add(Line("${i + 1}.", x, y, size))
                                rows[i].forEach { line ->
                                    lines.add(Line(line, x + indent, y, size))
                                    y += lh
                                }
                                y += spacing
                            }
                        }
                        return Layout(landscape, columns, size, headingSize, w, h, lines)
                    }
                }
            }
        }
        return null
    }

    private fun wrap(text: String, width: Double, size: Double, metrics: Metrics): List<String>? {
        if (width <= 0 || !width.isFinite()) return null
        val result = mutableListOf<String>()
        var current = ""
        for (word in text.split(" ")) {
            val joined = if (current.isEmpty()) word else "$current $word"
            if (metrics.width(joined, size) <= width) { current = joined; continue }
            if (current.isNotEmpty()) result.add(current)
            current = ""
            // Break long unspaced words at Unicode character boundaries, not UTF-16 units.
            val breaker = java.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT)
            breaker.setText(word)
            var start = breaker.first()
            var end = breaker.next()
            while (end != java.text.BreakIterator.DONE) {
                val part = word.substring(start, end)
                if (metrics.width(part, size) > width) return null
                if (current.isNotEmpty() && metrics.width(current + part, size) > width) {
                    result.add(current); current = ""
                }
                current += part
                start = end; end = breaker.next()
            }
        }
        if (current.isNotEmpty()) result.add(current)
        return result
    }
}
