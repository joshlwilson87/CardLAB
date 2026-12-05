package com.cardlab.android

data class CardDimensions(val width: Double = 54.0, val height: Double = 85.6,
    val clearance: Double = 0.8, val cornerRadius: Double = 3.0, val bleed: Double = 1.0) {
    init {
        require(width.isFinite() && height.isFinite() && width in 10.0..190.0 && height in 10.0..277.0)
        require(clearance.isFinite() && clearance >= 0 && clearance * 2 < minOf(width,height))
        require(cornerRadius.isFinite() && cornerRadius in 0.0..minOf(width,height)/2)
        require(bleed.isFinite() && bleed in 0.0..5.0)
    }
    val trimWidth get() = width - 2 * clearance
    val trimHeight get() = height - 2 * clearance
    val printWidth get() = trimWidth + 2 * bleed
    val printHeight get() = trimHeight + 2 * bleed
    val printRadius get() = (cornerRadius - clearance).coerceAtLeast(0.0) + bleed
}
data class StudioPlacement(val index: Int, val page: Int, val x: Double, val y: Double,
    val width: Double, val height: Double, val rotated: Boolean)

object StudioGeometry {
    const val PAGE_WIDTH = 210.0
    const val PAGE_HEIGHT = 297.0
    const val MARGIN = 6.0
    const val FOOTER = 8.0
    const val GAP = 1.0
    fun points(mm: Double): Float = (mm * 72.0 / 25.4).toFloat()
    internal fun imageFrame(dimensions: CardDimensions, aspect: Double,
                            maxWidth: Float = .8f, maxHeight: Float = .8f): Pair<Float, Float> {
        require(aspect.isFinite() && aspect > 0)
        // Bound unrealistic ratios without widening ordinary images or distorting them during gestures.
        val normalized = (aspect.coerceIn(1e-6, 1e6) * dimensions.printHeight / dimensions.printWidth)
        return minOf(maxWidth.toDouble(), maxHeight * normalized).toFloat() to
            minOf(maxHeight.toDouble(), maxWidth / normalized).toFloat()
    }

    internal fun scaleFrame(width: Float, height: Float, factor: Float): Pair<Float, Float> {
        val larger = maxOf(width, height)
        val actual = factor.coerceIn(.03f / larger, 3f / larger)
        return width * actual to height * actual
    }

    // Shelf packing preserves queue order, allows mixed sizes, and prefers the
    // orientation with more columns when starting a new row.
    fun pack(cards: List<CardDimensions>): List<StudioPlacement> {
        val portrait = packShelves(cards, false)
        val landscape = packShelves(cards, true)
        return if ((landscape.lastOrNull()?.page ?: 0) < (portrait.lastOrNull()?.page ?: 0)) landscape else portrait
    }
    private fun packShelves(cards: List<CardDimensions>, preferRotated: Boolean): List<StudioPlacement> {
        var page = 0
        var x = MARGIN
        var y = MARGIN
        var rowHeight = 0.0
        val right = PAGE_WIDTH - MARGIN
        val bottom = PAGE_HEIGHT - MARGIN - FOOTER
        return cards.mapIndexed { index, d ->
            val orientations = listOf(Triple(d.printWidth,d.printHeight,false),
                Triple(d.printHeight,d.printWidth,true))
            fun choose() = orientations.filter { (w,h,_) ->
                x+w <= right+1e-7 && y+maxOf(h,rowHeight) <= bottom+1e-7
            }.filter { (_,h,_) -> rowHeight == 0.0 || h <= rowHeight+1e-7 }.maxWithOrNull(compareBy<Triple<Double,Double,Boolean>> {
                if (it.third == preferRotated) 1 else 0
            }.thenBy {
                kotlin.math.floor((right-x+GAP)/(it.first+GAP))
            }.thenBy { -it.second })
            var selected = choose()
            if (selected == null && rowHeight > 0) {
                x = MARGIN; y += rowHeight+GAP; rowHeight = 0.0
                selected = choose()
            }
            if (selected == null) {
                page++; x=MARGIN; y=MARGIN; rowHeight=0.0
                selected=choose()
            }
            val (w,h,rotated) = requireNotNull(selected) { "Card does not fit A4 printable area" }
            StudioPlacement(index,page,x,y,w,h,rotated).also {
                x += w+GAP; rowHeight=maxOf(rowHeight,h)
            }
        }
    }
}
