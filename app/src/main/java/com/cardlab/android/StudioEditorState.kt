package com.cardlab.android

import androidx.compose.runtime.*
import java.util.UUID
import kotlin.math.*

class StudioEditorState(initial:StudioDesign) {
    var design by mutableStateOf(initial)
        private set
    var back by mutableStateOf(false)
        private set
    var selectedId by mutableStateOf<String?>(null)
        private set
    private val undo=mutableStateListOf<StudioDesign>()
    private val redo=mutableStateListOf<StudioDesign>()
    private var gestureStart:StudioDesign?=null
    val canUndo get()=undo.isNotEmpty()
    val canRedo get()=redo.isNotEmpty()
    val layers get()=if(back) design.backLayers.orEmpty() else design.layers
    val selected get()=layers.firstOrNull{it.id==selectedId}
    private fun remember(old:StudioDesign) {
        undo.add(old);if(undo.size>60)undo.removeAt(0);redo.clear()
    }
    fun change(next:StudioDesign) {
        if(next==design)return
        if(gestureStart==null)remember(design)
        design=next
    }
    fun beginGesture(){if(gestureStart==null)gestureStart=design}
    fun endGesture(){gestureStart?.let{if(it!=design)remember(it)};gestureStart=null}
    fun cancelGesture(){gestureStart?.let{design=it};gestureStart=null}
    fun undo(){endGesture();if(canUndo){redo.add(design);design=undo.removeAt(undo.lastIndex);validateSelection()}}
    fun redo(){endGesture();if(canRedo){undo.add(design);design=redo.removeAt(redo.lastIndex);validateSelection()}}
    private fun validateSelection(){if(design.backLayers==null)back=false;if(selected==null)selectedId=null}
    fun background(transform:(StudioBackground)->StudioBackground){
        val next=transform(design.style(back))
        change(if(back)design.copy(rearStyle=next) else design.copy(background=next.color,gradientEnd=next.end,gradientAngle=next.angle,rearStyle=design.rearStyle ?: if(design.backLayers!=null)design.style(true) else null))
    }
    fun side(value:Boolean){endGesture();if(value && design.backLayers==null)change(design.copy(backLayers=emptyList(),rearStyle=design.style(false)));back=value;selectedId=null}
    internal fun replaceRearTracklist(layers: List<StudioLayer>) {
        if (!back) return
        endGesture()
        change(design.copy(backLayers = layers))
        select(null)
    }
    fun select(id:String?){selectedId=id?.takeIf{key->layers.any{it.id==key}}}
    private fun replace(next:List<StudioLayer>)=change(if(back)design.copy(backLayers=next)else design.copy(layers=next))
    fun add(kind:StudioLayerKind,imageRef:String?=null,imageAspect:Double?=null){
        var layer=StudioLayer(kind=kind,text=if(kind==StudioLayerKind.TEXT)"Your text" else "",imageRef=imageRef,crop=kind!=StudioLayerKind.IMAGE)
        if(kind==StudioLayerKind.IMAGE && imageAspect!=null && imageAspect.isFinite() && imageAspect>0){
            val (w, h) = StudioGeometry.imageFrame(design.dimensions, imageAspect)
            layer=layer.copy(x=(1f-w)/2,y=(1f-h)/2,width=w,height=h)
        }
        replace(layers+layer);select(layer.id)
    }
    fun decorate(symbol:String){
        val layer=StudioLayer(kind=StudioLayerKind.TEXT,text=symbol,x=.32f,y=.3f,width=.36f,height=.25f,fontSize=.26f,bold=false)
        replace(layers+layer);select(layer.id)
    }
    fun edit(transform:(StudioLayer)->StudioLayer){val id=selectedId?:return;replace(layers.map{if(it.id==id)transform(it)else it})}
    fun remove(){val s=selected?:return;if(s.locked)return;replace(layers.filterNot{it.id==s.id});selectedId=null}
    fun duplicate(){val s=selected?:return;val copy=s.copy(id=UUID.randomUUID().toString(),x=s.x+.03f,y=s.y+.03f,locked=false);replace(layers+copy);select(copy.id)}
    fun reorder(delta:Int){val i=layers.indexOfFirst{it.id==selectedId};if(i<0)return;val j=(i+delta).coerceIn(0,layers.lastIndex);if(i==j)return;replace(layers.toMutableList().apply{add(j,removeAt(i))})}
    fun move(dx:Float,dy:Float){edit{if(it.locked)it else it.copy(x=(it.x+dx).coerceIn(-it.width+.03f,.97f),y=(it.y+dy).coerceIn(-it.height+.03f,.97f))}}
    fun transform(scale:Float,angle:Float){edit{if(it.locked)it else {
        val (w, h) = StudioGeometry.scaleFrame(it.width, it.height, scale)
        it.copy(x=it.x+(it.width-w)/2,y=it.y+(it.height-h)/2,width=w,height=h,rotation=(it.rotation+angle)%360f)
    }}}
    fun fitImageFrame(aspect: Double) {
        edit { layer ->
            if (layer.kind != StudioLayerKind.IMAGE || layer.locked) layer else {
                val (w, h) = StudioGeometry.imageFrame(design.dimensions, aspect, layer.width, layer.height)
                layer.copy(x = layer.x + (layer.width - w) / 2, y = layer.y + (layer.height - h) / 2,
                    width = w, height = h, crop = false, zoom = 1f, panX = 0f, panY = 0f)
            }
        }
    }

    fun hit(x:Float,y:Float):String? {
        val ratio=(design.dimensions.printWidth/design.dimensions.printHeight).toFloat()
        return layers.asReversed().firstOrNull{
            val dx=(x-it.x-it.width/2)*ratio;val dy=y-it.y-it.height/2
            val a=-it.rotation*PI/180
            val rx=(dx*cos(a)-dy*sin(a))/ratio;val ry=dx*sin(a)+dy*cos(a)
            abs(rx)<=it.width/2 && abs(ry)<=it.height/2
        }?.id
    }
}
