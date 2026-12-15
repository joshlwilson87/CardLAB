package com.cardlab.android

import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.StaticLayout
import android.text.Layout
import kotlin.math.ceil

/** Uses the same typeface and physical point units as StudioLayerRenderer. */
object StudioTracklistLayers {
    data class Result(val layout: StudioTracklistLayout.Layout, val layers: List<StudioLayer>)

    fun generate(
        dimensions: CardDimensions,
        titles: List<String>,
        header: String? = null,
        orientation: StudioTracklistLayout.Orientation = StudioTracklistLayout.Orientation.AUTO,
        font: StudioFont = StudioFont.SANS,
        color: Int = 0xff24232a.toInt()
    ): Result? {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(font.androidFamily(), Typeface.NORMAL)
        }
        val metrics = object : StudioTracklistLayout.Metrics {
            override fun width(text: String, sizePt: Double): Double {
                paint.textSize = sizePt.toFloat()
                // Reserve room for integer StaticLayout widths and glyph overhang.
                val bounds = android.graphics.Rect()
                paint.getTextBounds(text, 0, text.length, bounds)
                return ceil(maxOf(paint.measureText(text), bounds.right.toFloat()).toDouble()) + 2.0
            }
            override fun lineHeight(sizePt: Double): Double {
                paint.textSize = sizePt.toFloat()
                val fm = paint.fontMetricsInt
                return (fm.descent - fm.ascent + 2).toDouble()
            }
        }
        val layout = StudioTracklistLayout.fit(titles, header, metrics, orientation,
            dimensions.trimWidth, dimensions.trimHeight) ?: return null
        val w = StudioGeometry.points(dimensions.printWidth)
        val h = StudioGeometry.points(dimensions.printHeight)
        val bleed = StudioGeometry.points(dimensions.bleed).toDouble()
        val layers = layout.lines.map { line ->
            val lw = metrics.width(line.text, line.sizePt)
            val lh = metrics.lineHeight(line.sizePt)
            paint.textSize = line.sizePt.toFloat()
            val measured = StaticLayout.Builder.obtain(line.text, 0, line.text.length, paint, lw.toInt())
                .setIncludePad(false).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
            // Never return a candidate that would wrap or shrink in the shared renderer.
            if (measured.lineCount != 1 || measured.height > lh) return null
            val cx = line.x + lw / 2 + bleed
            val cy = line.top + lh / 2 + bleed
            val (px, py) = if (layout.landscape) (w - cy) to cx else cx to cy
            StudioLayer(kind = StudioLayerKind.TEXT,
                x = ((px - lw / 2) / w).toFloat(),
                y = ((py - lh / 2) / h).toFloat(),
                width = (lw / w).toFloat(), height = (lh / h).toFloat(),
                rotation = if (layout.landscape) 90f else 0f,
                text = line.text, font = font, fontSize = (line.sizePt / w).toFloat(),
                bold = false, align = StudioAlign.LEFT, color = color)
        }
        return Result(layout, layers)
    }
}
