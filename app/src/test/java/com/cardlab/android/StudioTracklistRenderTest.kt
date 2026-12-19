package com.cardlab.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.ceil

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StudioTracklistRenderTest {
    @Test fun renderAtPhysicalSizeAndWriteAcceptanceImages() {
        val titles = listOf("Morning Light", "Along the River", "The Paper Kite", "Café Lights", "夕暮れの歌",
            "A Little Further Down the Road", "Déjà vu", "Lullaby", "Window Seat", "Moonrise")
        val counts = listOf(10, 16, 24, 32, 40)
        val output = File("build/outputs/tracklist").apply { mkdirs() }
        val items = mutableListOf<StudioPrintItem>()
        val dimensions = CardDimensions()
        val w = StudioGeometry.points(dimensions.printWidth)
        val h = StudioGeometry.points(dimensions.printHeight)
        for (count in counts) {
            val input = List(count) { titles[it % titles.size] }
            val orientation = if (count == 16) StudioTracklistLayout.Orientation.LANDSCAPE
                else StudioTracklistLayout.Orientation.AUTO
            val result = requireNotNull(StudioTracklistLayers.generate(dimensions, input, "$count tracks", orientation)) {
                "$count tracks did not fit"
            }
            assertTrue("$count tracks readability", result.layout.fontPt in 6.0..12.0)
            if (count <= 24) assertTrue("$count tracks: ${result.layout.fontPt}", result.layout.fontPt >= 8)
            if (count == 16) assertTrue(result.layout.landscape)
            if (count == 10) {
                val headingLines = result.layout.lines.takeWhile { it.text != "1." }.size
                assertTrue("Long titles should wrap", result.layers.size > 2 * count + headingLines)
            }
            assertEquals((1..count).map { "$it." }, result.layers.map { it.text }.filter { it.matches(Regex("[0-9]+[.]")) })
            assertTrue(result.layers.any { it.text == "夕暮れの歌" || it.text.contains("暮") })
            val front = StudioLayer(kind = StudioLayerKind.TEXT, text = "Front")
            val original = StudioDesign(title = "$count tracks", dimensions = dimensions, layers = listOf(front),
                background = Color.WHITE, backLayers = emptyList(), canvaDesignId = "front-link", rearCanvaId = "rear-link")
            val editor = StudioEditorState(original)
            editor.replaceRearTracklist(result.layers)
            assertEquals(original, editor.design)
            editor.side(true)
            editor.replaceRearTracklist(result.layers)
            val restored = StudioDesign.read(editor.design.json())
            assertEquals(original.layers, restored.layers)
            assertEquals(original.canvaId(false), restored.canvaId(false))
            assertEquals(original.canvaId(true), restored.canvaId(true))
            assertEquals(result.layers, restored.backLayers)
            editor.undo()
            assertEquals(original, editor.design)

            val scale = 4f
            val bitmap = Bitmap.createBitmap(ceil(w * scale).toInt(), ceil(h * scale).toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.scale(scale, scale)
            StudioLayerRenderer.draw(canvas, restored, emptyMap(), back = true, cuttingBorder = false)
            val safe = StudioGeometry.points(dimensions.bleed + 2.0) * scale
            var darkPixels = 0
            for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                if (Color.alpha(pixel) >= 128 && Color.red(pixel) < 150) {
                    darkPixels++
                    assertTrue("Ink outside safe area for $count at $x,$y",
                        x + 1 >= safe && y + 1 >= safe && x <= w * scale - safe && y <= h * scale - safe)
                }
            }
            assertTrue("Missing tracklist ink for $count", darkPixels > count * 100)
            StudioLayerRenderer.draw(canvas, restored, emptyMap(), back = true)
            File(output, "$count.png").outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            bitmap.recycle()
            items += StudioPrintItem(restored, back = true)
            println("$count tracks: ${result.layout.fontPt} pt, ${result.layout.columns} columns, landscape=${result.layout.landscape}, font=${result.layers.first().font}")
        }

        val placements = StudioGeometry.pack(items.map { it.design.dimensions })
        File(output, "placements.tsv").writeText(placements.joinToString("\n", postfix = "\n") {
            listOf(counts[it.index], it.page, it.x, it.y, it.width, it.height, it.rotated).joinToString("\t")
        })
        assertEquals(56.4 * 72 / 25.4, w.toDouble(), .0001)
        assertEquals(88.0 * 72 / 25.4, h.toDouble(), .0001)
    }
}
