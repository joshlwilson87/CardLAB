package com.cardlab.android

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.text.Layout
import android.text.TextPaint
import kotlin.math.ceil
import kotlin.math.min

object StudioTracklistLayers {
    data class Result(val layout: StudioTracklistLayout.Layout, val layers: List<StudioLayer>)

    fun generate(
        dimensions: CardDimensions,
        titles: List<String>,
        header: String? = null,
        orientation: StudioTracklistLayout.Orientation = StudioTracklistLayout.Orientation.AUTO,
        font: StudioFont = StudioFont.SANS,
        color: Int = 0xff24232a.toInt(),
        singleLine: Boolean = false
    ): Result? {
        val regular = measure(dimensions, titles, header, orientation, font, color, singleLine)
        if (font != StudioFont.SANS || regular?.layout?.readabilityWarning == false) return regular
        val condensed = measure(dimensions, titles, header, orientation, StudioFont.CONDENSED, color, singleLine)
        return if (condensed != null && condensed.layout.fontPt > (regular?.layout?.fontPt ?: 0.0)) condensed else regular
    }

    private fun measure(
        dimensions: CardDimensions,
        titles: List<String>,
        header: String?,
        orientation: StudioTracklistLayout.Orientation,
        font: StudioFont,
        color: Int,
        singleLine: Boolean
    ): Result? {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(font.androidFamily(), Typeface.NORMAL)
        }
        val bounds = Rect()
        val widths = mutableMapOf<Pair<String, Double>, Double>()
        val metrics = object : StudioTracklistLayout.Metrics {
            override fun width(text: String, sizePt: Double): Double = widths.getOrPut(text to sizePt) {
                paint.textSize = sizePt.toFloat()
                paint.getTextBounds(text, 0, text.length, bounds)
                ceil(maxOf(paint.measureText(text), bounds.right.toFloat()).toDouble()) + 2.0
            }
            override fun lineHeight(sizePt: Double): Double {
                paint.textSize = sizePt.toFloat()
                val fm = paint.fontMetricsInt
                return fm.descent - fm.ascent + 0.5
            }
        }
        val w = StudioGeometry.points(dimensions.printWidth)
        val h = StudioGeometry.points(dimensions.printHeight)
        val bleed = StudioGeometry.points(dimensions.bleed).toDouble()
        val trimRadius = (dimensions.cornerRadius - dimensions.clearance).coerceIn(
            0.0, min(dimensions.trimWidth, dimensions.trimHeight) / 2
        )
        val inset = maxOf(2.0, trimRadius * (1.0 - 1.0 / kotlin.math.sqrt(2.0)) + .25)
        var result: Result? = null
        StudioTracklistLayout.fit(titles, header, metrics, orientation, dimensions.trimWidth, dimensions.trimHeight, inset, singleLine) { layout ->
            val layers = layout.lines.map { line ->
                val lw = metrics.width(line.text, line.sizePt)
                val lh = metrics.lineHeight(line.sizePt)
                val cx = line.x + lw / 2 + bleed
                val cy = line.top + lh / 2 + bleed
                val (px, py) = if (layout.landscape) (w - cy) to cx else cx to cy
                StudioLayer(kind = StudioLayerKind.TEXT,
                    x = ((px - lw / 2) / w).toFloat(), y = ((py - lh / 2) / h).toFloat(),
                    width = (lw / w).toFloat(), height = (lh / h).toFloat(),
                    rotation = if (layout.landscape) 90f else 0f,
                    text = line.text, font = font, fontSize = (line.sizePt / w).toFloat(),
                    bold = false, align = StudioAlign.LEFT, color = color)
            }
            // Check the precise normalized coordinates and text fitting used when printing.
            val fits = layers.all { layer ->
                val intended = layer.fontSize * w
                paint.textSize = intended
                val measured = fitStudioText(layer.text, paint, layer.width * w, layer.height * h, Layout.Alignment.ALIGN_NORMAL)
                paint.textSize == intended && measured.lineCount == 1 && measured.getEllipsisCount(0) == 0 &&
                    measured.getLineEnd(0) == layer.text.length && measured.height <= layer.height * h
            }
            if (fits) result = Result(layout, layers)
            fits
        }
        return result
    }
}
