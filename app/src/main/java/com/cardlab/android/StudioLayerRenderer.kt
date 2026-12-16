package com.cardlab.android

import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.*

object StudioLayerRenderer {
    fun draw(canvas: Canvas, design: StudioDesign, images: Map<String, Bitmap>,
             back: Boolean = false, cuttingBorder: Boolean = true, editingLayer: String? = null) {
        val d = design.dimensions
        val w = StudioGeometry.points(d.printWidth)
        val h = StudioGeometry.points(d.printHeight)
        val radius = StudioGeometry.points(d.printRadius).coerceAtMost(min(w,h)/2)
        val outline = Path().apply { addRoundRect(RectF(0f,0f,w,h),radius,radius,Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(outline)
        val backgroundStyle=design.style(back)
        val end=backgroundStyle.end
        if(end==null)canvas.drawColor(backgroundStyle.color)
        else {
            val angle=backgroundStyle.angle*PI/180
            val dx=cos(angle).toFloat();val dy=sin(angle).toFloat()
            val extent=(abs(dx)*w+abs(dy)*h)/2
            val paint=Paint().apply{shader=LinearGradient(w/2-dx*extent,h/2-dy*extent,w/2+dx*extent,h/2+dy*extent,backgroundStyle.color,end,Shader.TileMode.CLAMP)}
            canvas.drawRect(0f,0f,w,h,paint)
        }
        for(layer in if(back) design.backLayers.orEmpty() else design.layers) {
            if (layer.id == editingLayer) continue
            val lw=layer.width*w; val lh=layer.height*h
            canvas.save()
            canvas.translate(layer.x*w,layer.y*h)
            canvas.rotate(layer.rotation,lw/2,lh/2)
            val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                color=layer.color
                alpha=(Color.alpha(layer.color)*layer.opacity).roundToInt()
            }
            val rect=RectF(0f,0f,lw,lh)
            when(layer.kind) {
                StudioLayerKind.RECTANGLE -> {
                    val r=(layer.radius*w).coerceIn(0f,min(lw,lh)/2)
                    canvas.drawRoundRect(rect,r,r,paint)
                }
                StudioLayerKind.ELLIPSE -> canvas.drawOval(rect,paint)
                StudioLayerKind.LINE -> {
                    paint.strokeWidth=(layer.radius*w).coerceAtLeast(.5f)
                    paint.strokeCap=Paint.Cap.ROUND
                    canvas.drawLine(0f,lh/2,lw,lh/2,paint)
                }
                StudioLayerKind.IMAGE -> {
                    val image=layer.imageRef?.let{images[it]}
                    if(image!=null) {
                        val sx=lw/image.width; val sy=lh/image.height
                        val scale=(if(layer.crop) max(sx,sy) else min(sx,sy))*layer.zoom
                        val iw=image.width*scale;val ih=image.height*scale
                        val x=(lw-iw)/2+(iw-lw).coerceAtLeast(0f)*layer.panX.coerceIn(-1f,1f)/2
                        val y=(lh-ih)/2+(ih-lh).coerceAtLeast(0f)*layer.panY.coerceIn(-1f,1f)/2
                        paint.alpha=(255*layer.opacity).roundToInt()
                        canvas.clipRect(rect)
                        canvas.drawBitmap(image,null,RectF(x,y,x+iw,y+ih),paint)
                    }
                }
                StudioLayerKind.TEXT -> {
                    val family = layer.font.androidFamily()
                    val style=when {
                        layer.bold && layer.italic -> Typeface.BOLD_ITALIC
                        layer.bold -> Typeface.BOLD
                        layer.italic -> Typeface.ITALIC
                        else -> Typeface.NORMAL
                    }
                    val tp=TextPaint(paint).apply { typeface=Typeface.create(family,style);textSize=layer.fontSize*w }
                    val alignment=when(layer.align) {
                        StudioAlign.LEFT -> Layout.Alignment.ALIGN_NORMAL
                        StudioAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
                        StudioAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
                    }
                    val text = fitStudioText(layer.text, tp, lw, lh, alignment)
                    canvas.clipRect(rect)
                    canvas.translate(0f,((lh-text.height)/2).coerceAtLeast(0f))
                    text.draw(canvas)
                }
            }
            canvas.restore()
        }
        canvas.restore()
        if(cuttingBorder && d.bleed>0) canvas.drawPath(outline,Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color=Color.BLACK;this.style=Paint.Style.STROKE;strokeWidth=.6f
        })
    }
}

internal fun fitStudioText(value: String, paint: TextPaint, width: Float, height: Float,
                           alignment: Layout.Alignment): StaticLayout {
    fun layout() = StaticLayout.Builder.obtain(value, 0, value.length, paint, width.toInt().coerceAtLeast(1))
        .setAlignment(alignment).setIncludePad(false).setEllipsize(TextUtils.TruncateAt.END)
        .setMaxLines((height / paint.textSize).toInt().coerceAtLeast(1)).build()
    var result = layout()
    while (result.height > height && paint.textSize > 4f) {
        paint.textSize -= .5f
        result = layout()
    }
    return result
}

internal fun StudioFont.androidFamily(): String = when (this) {
    StudioFont.SANS -> "sans-serif"
    StudioFont.SERIF -> "serif"
    StudioFont.MONOSPACE -> "monospace"
    StudioFont.CONDENSED -> "sans-serif-condensed"
    StudioFont.ROUNDED -> "sans-serif-medium"
    StudioFont.LIGHT -> "sans-serif-light"
    StudioFont.BLACK -> "sans-serif-black"
    StudioFont.HANDWRITTEN -> "casual"
    StudioFont.DISPLAY -> "serif-monospace"
}
