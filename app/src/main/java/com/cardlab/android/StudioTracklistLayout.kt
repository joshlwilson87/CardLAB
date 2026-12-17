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
        insetMm: Double = 2.0, singleLine: Boolean = false, accept: (Layout) -> Boolean = { true }): Layout? {
        require(trimWidthMm.isFinite() && trimHeightMm.isFinite() && insetMm.isFinite())
        require(insetMm >= 0)
        if (titles.isEmpty() || trimWidthMm <= 2 * insetMm || trimHeightMm <= 2 * insetMm) return null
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
        if (titles.size * metrics.lineHeight(6.0) > 3 * (maxOf(trimWidthMm, trimHeightMm) * PT_PER_MM - 2 * margin)) return null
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
                    val headingLines = if (headingSize > 0) {
                        wrap(heading!!, w - 2 * margin, headingSize, metrics,
                            ((h - 2 * margin) / metrics.lineHeight(headingSize)).toInt()) ?: continue
                    } else emptyList()
                    val headerHeight = if (headingLines.isEmpty()) 0.0 else headingLines.size * metrics.lineHeight(headingSize) + 3.0
                    val availableHeight = h - 2 * margin - headerHeight
                    val lh = metrics.lineHeight(size)
                    if (!lh.isFinite() || lh <= 0 || availableHeight <= 0) continue
                    val indent = tracks.indices.maxOf { metrics.width("${it + 1}. ", size) }
                    if (!indent.isFinite() || cw <= indent) continue
                    val wrapped = tracks.map {
                        if (singleLine) ellipsize(it, cw - indent, size, metrics)?.let(::listOf)
                        else wrap(it, cw - indent, size, metrics, (availableHeight / lh).toInt())
                    }
                    if (wrapped.any { it == null }) continue
                    val rows = wrapped.filterNotNull()
                    for (spacing in listOf(size * .4, size * .2, 0.0)) {
                        // Find the minimum feasible maximum column height, then
                        // distribute contiguous tracks without splitting wrapped rows.
                        val heights = rows.map { it.size * lh + spacing }
                        val limit = availableHeight + spacing
                        fun required(cap: Double): Int {
                            var groups = 1
                            var used = 0.0
                            for (height in heights) {
                                if (height > cap + 1e-7) return Int.MAX_VALUE
                                if (used + height > cap + 1e-7) { groups++; used = 0.0 }
                                used += height
                            }
                            return groups
                        }
                        if (required(limit) > columns) continue
                        var low = heights.maxOrNull()!!
                        var high = limit
                        repeat(40) {
                            val mid = (low + high) / 2
                            if (required(mid) <= columns) high = mid else low = mid
                        }
                        val groups = mutableListOf<MutableList<Int>>()
                        var used = 0.0
                        for (i in heights.indices) {
                            if (groups.isEmpty() || used + heights[i] > high + 1e-7 ||
                                (groups.last().isNotEmpty() && tracks.size - i == columns - groups.size)) {
                                groups.add(mutableListOf())
                                used = 0.0
                            }
                            groups.last().add(i)
                            used += heights[i]
                        }
                        if (groups.size != columns || groups.any { group -> group.sumOf { heights[it] } > limit + 1e-7 }) continue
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
                        val candidate = Layout(landscape, columns, size, headingSize, w, h, lines)
                        if (accept(candidate)) return candidate
                    }
                }
            }
        }
        return null
    }

    private fun ellipsize(text: String, width: Double, size: Double, metrics: Metrics): String? {
        if (metrics.width(text, size) <= width) return text
        val suffix = "…"
        if (metrics.width(suffix, size) > width) return null
        val breaker = java.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT)
        breaker.setText(text)
        var end = breaker.last()
        while (end != java.text.BreakIterator.DONE && end > 0) {
            end = breaker.previous()
            if (end < 0) break
            val candidate = text.substring(0, end).trimEnd() + suffix
            if (metrics.width(candidate, size) <= width) return candidate
        }
        return suffix
    }

    private fun wrap(text: String, width: Double, size: Double, metrics: Metrics, maxLines: Int): List<String>? {
        if (width <= 0 || !width.isFinite() || maxLines < 1) return null
        val result = mutableListOf<String>()
        var current = ""
        for (word in text.split(" ")) {
            val joined = if (current.isEmpty()) word else "$current $word"
            if (metrics.width(joined, size) <= width) { current = joined; continue }
            if (current.isNotEmpty()) {
                result.add(current)
                if (result.size == maxLines) return null
            }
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
                    result.add(current)
                    if (result.size == maxLines) return null
                    current = ""
                }
                current += part
                start = end; end = breaker.next()
            }
        }
        if (current.isNotEmpty()) result.add(current)
        return result
    }
}
