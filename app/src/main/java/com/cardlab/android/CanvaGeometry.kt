package com.cardlab.android

import kotlin.math.*

data class CanvaPixels(val width:Int,val height:Int)
object CanvaGeometry {
    fun pixels(d:CardDimensions):CanvaPixels {
        val w=d.printWidth;val h=d.printHeight
        val scale=minOf(20.0,8000/w,8000/h,sqrt(24990000/(w*h)))
        val p=CanvaPixels((w*scale).roundToInt(),(h*scale).roundToInt())
        require(p.width in 40..8000 && p.height in 40..8000 && p.width.toLong()*p.height<=25000000)
        return p
    }
    fun matches(d:CardDimensions,width:Int,height:Int):Boolean =
        width>0 && height>0 && abs((width.toDouble()/height)/(d.printWidth/d.printHeight)-1)<.005
}
