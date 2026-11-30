package com.cardlab.android

import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min

data class StudioCover(val title: String, val dimensions: CardDimensions = CardDimensions(),
    val background: Int = 0xffffda75.toInt(), val foreground: Int = 0xff24232a.toInt(),
    val showTitle: Boolean = true, val fillArtwork: Boolean = false,
    val zoom: Float = 1f, val panX: Float = 0f, val panY: Float = 0f)

object StudioPdf {
    // Same renderer can be used for the editor preview and the exported PDF.
    fun drawCover(canvas: Canvas, cover: StudioCover, image: Bitmap?) {
        val d = cover.dimensions
        val w = StudioGeometry.points(d.printWidth)
        val h = StudioGeometry.points(d.printHeight)
        val bleed = StudioGeometry.points(d.bleed)
        val radius = StudioGeometry.points(d.printRadius).coerceAtMost(min(w,h)/2)
        val bounds = RectF(0f,0f,w,h)
        val path = Path().apply { addRoundRect(bounds,radius,radius,Path.Direction.CW) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.save()
        canvas.clipPath(path)
        canvas.drawColor(cover.background)
        val inset = bleed + 6f
        val art = if (cover.fillArtwork && !cover.showTitle) bounds else
            RectF(inset,inset,w-inset,if(cover.showTitle) h*0.69f else h-inset)
        if(image != null && art.width()>0 && art.height()>0) {
            val scale = (if(cover.fillArtwork) max(art.width()/image.width,art.height()/image.height)
                else min(art.width()/image.width,art.height()/image.height)) * cover.zoom.coerceIn(1f,3f)
            val iw=image.width*scale; val ih=image.height*scale
            val dx=(iw-art.width()).coerceAtLeast(0f)*cover.panX.coerceIn(-1f,1f)/2
            val dy=(ih-art.height()).coerceAtLeast(0f)*cover.panY.coerceIn(-1f,1f)/2
            canvas.save(); canvas.clipRect(art)
            canvas.drawBitmap(image,null,RectF(art.centerX()-iw/2+dx,art.centerY()-ih/2+dy,
                art.centerX()+iw/2+dx,art.centerY()+ih/2+dy),paint)
            canvas.restore()
        }
        if(cover.showTitle) {
            val top=if(image==null) h*0.25f else h*0.72f
            val available=(h-top-inset).coerceAtLeast(1f)
            val textWidth=(w-2*inset).toInt().coerceAtLeast(1)
            val tp=TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color=cover.foreground; typeface=Typeface.create("sans-serif",Typeface.BOLD)
                textSize=min(w*0.11f,24f)
            }
            fun layout()=StaticLayout.Builder.obtain(cover.title,0,cover.title.length,tp,textWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false)
                .setMaxLines(4).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            var lines=layout()
            while(lines.height>available && tp.textSize>6f){tp.textSize-=1f;lines=layout()}
            canvas.save();canvas.clipRect(inset,top,w-inset,h-inset)
            canvas.translate(inset,top+(available-lines.height).coerceAtLeast(0f)/2)
            lines.draw(canvas);canvas.restore()
        }
        canvas.restore()
        paint.color=Color.BLACK;paint.style=Paint.Style.STROKE;paint.strokeWidth=0.6f
        if(d.bleed>0) canvas.drawPath(path,paint)
    }

    fun export(covers: List<StudioCover>, images: List<Bitmap?>, output: OutputStream) {
        require(covers.isNotEmpty() && covers.size==images.size)
        val placements=StudioGeometry.pack(covers.map{it.dimensions})
        val doc=PdfDocument()
        try {
            for((pageIndex,items) in placements.groupBy{it.page}) {
                val page=doc.startPage(PdfDocument.PageInfo.Builder(595,842,pageIndex+1).create())
                val c=page.canvas
                for(p in items) {
                    c.save();c.translate(StudioGeometry.points(p.x),StudioGeometry.points(p.y))
                    if(p.rotated){c.translate(StudioGeometry.points(p.width),0f);c.rotate(90f)}
                    drawCover(c,covers[p.index],images[p.index]);c.restore()
                }
                val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.BLACK;textSize=7f}
                val instructions=if(covers.all{it.dimensions.bleed==1.0})
                    "Print actual size (100%). Cut 1 mm inside border. Round corners."
                    else "Print actual size (100%). Follow each design's cutting allowance."
                c.drawText(instructions,StudioGeometry.points(10.0),StudioGeometry.points(284.0),paint)
                val x=StudioGeometry.points(10.0);val y=StudioGeometry.points(288.0)
                c.drawLine(x,y,x+StudioGeometry.points(50.0),y,paint)
                c.drawLine(x,y-2,x,y+2,paint)
                c.drawLine(x+StudioGeometry.points(50.0),y-2,x+StudioGeometry.points(50.0),y+2,paint)
                c.drawText("50 mm calibration",x+StudioGeometry.points(52.0),y+2,paint)
                doc.finishPage(page)
            }
            doc.writeTo(output)
        } finally { doc.close() }
    }
}
