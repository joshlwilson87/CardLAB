package com.cardlab.android

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class StudioLayerKind { TEXT, IMAGE, RECTANGLE, ELLIPSE, LINE }
enum class StudioFont { SANS, SERIF, MONOSPACE, CONDENSED, ROUNDED, LIGHT, BLACK, HANDWRITTEN, DISPLAY }
enum class StudioAlign { LEFT, CENTER, RIGHT }

data class StudioLayer(
    val id: String = UUID.randomUUID().toString(),
    val kind: StudioLayerKind,
    val x: Float = .1f, val y: Float = .1f,
    val width: Float = .8f, val height: Float = .3f,
    val rotation: Float = 0f, val opacity: Float = 1f,
    val color: Int = 0xff24232a.toInt(),
    val text: String = "", val imageRef: String? = null,
    val font: StudioFont = StudioFont.SANS,
    val fontSize: Float = .10f, val bold: Boolean = true,
    val italic: Boolean = false, val align: StudioAlign = StudioAlign.CENTER,
    val crop: Boolean = true, val zoom: Float = 1f,
    val panX: Float = 0f, val panY: Float = 0f,
    val radius: Float = .05f, val locked: Boolean = false
) {
    init {
        require(listOf(x,y,width,height,rotation,opacity,fontSize,zoom,panX,panY,radius).all { it.isFinite() })
        require(width > 0 && height > 0 && opacity in 0f..1f && fontSize > 0 && zoom >= 1f)
    }
    fun json() = JSONObject().apply {
        put("id",id);put("kind",kind.name);put("x",x);put("y",y);put("width",width);put("height",height)
        put("rotation",rotation);put("opacity",opacity);put("color",color);put("text",text)
        put("imageRef",imageRef ?: JSONObject.NULL);put("font",font.name);put("fontSize",fontSize)
        put("bold",bold);put("italic",italic);put("align",align.name);put("crop",crop)
        put("zoom",zoom);put("panX",panX);put("panY",panY);put("radius",radius);put("locked",locked)
    }
    companion object {
        fun read(o: JSONObject) = StudioLayer(
            id=o.getString("id"),kind=StudioLayerKind.valueOf(o.getString("kind")),
            x=o.getDouble("x").toFloat(),y=o.getDouble("y").toFloat(),
            width=o.getDouble("width").toFloat(),height=o.getDouble("height").toFloat(),
            rotation=o.optDouble("rotation",0.0).toFloat(),opacity=o.optDouble("opacity",1.0).toFloat(),
            color=o.optInt("color",0xff24232a.toInt()),text=o.optString("text"),
            imageRef=if(o.isNull("imageRef")) null else o.getString("imageRef"),
            font=StudioFont.valueOf(o.optString("font","SANS")),fontSize=o.optDouble("fontSize",.1).toFloat(),
            bold=o.optBoolean("bold",true),italic=o.optBoolean("italic"),align=StudioAlign.valueOf(o.optString("align","CENTER")),
            crop=o.optBoolean("crop",true),zoom=o.optDouble("zoom",1.0).toFloat(),
            panX=o.optDouble("panX",0.0).toFloat(),panY=o.optDouble("panY",0.0).toFloat(),
            radius=o.optDouble("radius",.05).toFloat(),locked=o.optBoolean("locked"))
    }
}

data class StudioBackground(val color:Int,val end:Int?=null,val angle:Float=90f){
    fun json()=JSONObject().put("color",color).put("end",end ?: JSONObject.NULL).put("angle",angle)
    companion object {fun read(o:JSONObject)=StudioBackground(o.getInt("color"),if(o.isNull("end"))null else o.getInt("end"),o.optDouble("angle",90.0).toFloat())}
}

data class StudioDesign(
    val id: String = UUID.randomUUID().toString(), val playlistId: String? = null,
    val title: String, val dimensions: CardDimensions = CardDimensions(),
    val background: Int = 0xffffda75.toInt(), val layers: List<StudioLayer> = emptyList(),
    val backLayers: List<StudioLayer>? = null, val canvaDesignId: String? = null,
    val canvaEditUrl: String? = null,
    val gradientEnd: Int? = null, val gradientAngle: Float = 90f,
    val rearStyle: StudioBackground? = null,
    val rearCanvaId:String?=null, val rearCanvaUrl:String?=null,
    val playlistTitle: String? = null, val playlistArtwork: String? = null
) {
    fun style(back:Boolean)=if(back) rearStyle ?: StudioBackground(background,gradientEnd,gradientAngle) else StudioBackground(background,gradientEnd,gradientAngle)
    fun canvaId(back:Boolean)=if(back)rearCanvaId else canvaDesignId
    fun canvaUrl(back:Boolean)=if(back)rearCanvaUrl else canvaEditUrl
    fun linkCanva(back:Boolean,id:String?,url:String?)=if(back)copy(rearCanvaId=id,rearCanvaUrl=url) else copy(canvaDesignId=id,canvaEditUrl=url)
    fun resize(d:CardDimensions)=if(CanvaGeometry.pixels(d)==CanvaGeometry.pixels(dimensions))copy(dimensions=d)
        else copy(dimensions=d,canvaDesignId=null,canvaEditUrl=null,rearCanvaId=null,rearCanvaUrl=null)
    fun duplicate() = copy(id=UUID.randomUUID().toString(),canvaDesignId=null,canvaEditUrl=null,rearCanvaId=null,rearCanvaUrl=null)
    fun json() = JSONObject().apply {
        put("rearCanvaId",rearCanvaId ?: JSONObject.NULL);put("rearCanvaUrl",rearCanvaUrl ?: JSONObject.NULL);put("rearStyle",rearStyle?.json() ?: JSONObject.NULL);put("schema",1);put("id",id);put("playlistId",playlistId ?: JSONObject.NULL);put("title",title)
        put("gradientEnd",gradientEnd ?: JSONObject.NULL);put("gradientAngle",gradientAngle);put("background",background);put("dimensions",JSONObject().apply {
            put("width",dimensions.width);put("height",dimensions.height);put("clearance",dimensions.clearance)
            put("cornerRadius",dimensions.cornerRadius);put("bleed",dimensions.bleed)
        })
        put("playlistTitle",playlistTitle ?: JSONObject.NULL);put("playlistArtwork",playlistArtwork ?: JSONObject.NULL)
        put("layers",JSONArray(layers.map { it.json() }))
        put("backLayers",backLayers?.let { JSONArray(it.map { layer -> layer.json() }) } ?: JSONObject.NULL)
        put("canvaDesignId",canvaDesignId ?: JSONObject.NULL);put("canvaEditUrl",canvaEditUrl ?: JSONObject.NULL)
    }
    companion object {
        fun read(o: JSONObject): StudioDesign {
            require(o.getInt("schema")==1)
            val d=o.getJSONObject("dimensions")
            fun layers(a: JSONArray) = List(a.length()){StudioLayer.read(a.getJSONObject(it))}
            fun optional(key:String)=if(o.isNull(key)) null else o.getString(key)
            return StudioDesign(o.getString("id"),optional("playlistId"),o.getString("title"),
                CardDimensions(d.getDouble("width"),d.getDouble("height"),d.getDouble("clearance"),
                    d.getDouble("cornerRadius"),d.getDouble("bleed")),o.getInt("background"),
                layers(o.getJSONArray("layers")),o.optJSONArray("backLayers")?.let{layers(it)},
                optional("canvaDesignId"),optional("canvaEditUrl"),if(o.isNull("gradientEnd"))null else o.getInt("gradientEnd"),o.optDouble("gradientAngle",90.0).toFloat(),o.optJSONObject("rearStyle")?.let{StudioBackground.read(it)},optional("rearCanvaId"),optional("rearCanvaUrl"),optional("playlistTitle"),optional("playlistArtwork"))
        }
    }
}

object StudioTemplates {
    val names=listOf("Classic","Storybook","Playful","Midnight","Full artwork","Bold type")
    fun create(title:String, artwork:String?, playlistId:String?=null, style:Int=0): StudioDesign {
        val palettes=listOf(0xffffda75.toInt() to 0xff24232a.toInt(),
            0xff183e38.toInt() to 0xfff5e6bb.toInt(),0xffe99aaf.toInt() to 0xff592a4e.toInt(),
            0xff243256.toInt() to 0xfff6e0a1.toInt())
        val (bg,fg)=palettes[Math.floorMod(style,palettes.size)]
        val draft = StudioDesign(
            playlistId = playlistId, title = title, background = bg,
            playlistTitle = title.takeIf { playlistId != null },
            playlistArtwork = artwork.takeIf { playlistId != null }
        )
        if(style==4 && artwork!=null)return draft.copy(layers=listOf(
            StudioLayer(kind=StudioLayerKind.IMAGE,x=0f,y=0f,width=1f,height=1f,imageRef=artwork),
            StudioLayer(kind=StudioLayerKind.RECTANGLE,x=0f,y=.67f,width=1f,height=.33f,color=0xff24232a.toInt(),opacity=.82f,radius=0f),
            StudioLayer(kind=StudioLayerKind.TEXT,x=.07f,y=.70f,width=.86f,height=.25f,text=title,color=0xffffffff.toInt(),fontSize=.12f)))
        if(style==5)return draft.copy(gradientEnd=0xff243256.toInt(),layers=listOf(
            StudioLayer(kind=StudioLayerKind.TEXT,x=.08f,y=.12f,width=.84f,height=.76f,text=title,color=0xffffffff.toInt(),font=StudioFont.BLACK,fontSize=.19f)))
        val layers=mutableListOf<StudioLayer>()
        layers.add(StudioLayer(kind=StudioLayerKind.ELLIPSE,x=-.25f,y=-.18f,width=1.3f,height=.65f,color=fg,opacity=.12f))
        if(artwork!=null) layers.add(StudioLayer(kind=StudioLayerKind.IMAGE,x=.10f,y=.09f,width=.80f,height=.51f,imageRef=artwork))
        layers.add(StudioLayer(kind=StudioLayerKind.TEXT,x=.07f,y=if(artwork==null) .22f else .64f,
            width=.86f,height=if(artwork==null) .55f else .29f,text=title,color=fg,fontSize=.12f))
        return draft.copy(layers=layers)
    }
}
