package com.cardlab.android

import com.cardlab.android.tutorial.*

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate

@Composable
fun StudioEditorScreen(state:StudioEditorState, images:Map<String,Bitmap>,
    onImport:()->Unit,onSave:(StudioDesign)->Unit,onClose:()->Unit,
    snap: Boolean, workspaceActions: @Composable () -> Unit,
    onDesignInCanva: () -> Unit, onEditInCanva: () -> Unit, onUpdateArtwork: () -> Unit, onGenerateTracklist: () -> Unit = {}) {
    var editingText by remember { mutableStateOf<String?>(null) }
    val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val scroll = rememberScrollState()
    val textLayer = state.selected?.takeIf { it.id == editingText && it.kind == StudioLayerKind.TEXT && !it.locked }
    fun finishText() {
        state.endGesture()
        editingText = null
        keyboard?.hide()
    }
    fun editText(id: String?) {
        if (id == null) return
        state.endGesture()
        state.beginGesture()
        editingText = id
    }
    LaunchedEffect(textLayer?.id) {
        if (textLayer != null) { focusRequester.requestFocus(); keyboard?.show() }
    }
    DisposableEffect(state) { onDispose { state.endGesture() } }
    androidx.activity.compose.BackHandler(textLayer != null) { finishText() }
    var decorations by remember{mutableStateOf(false)}
    var panel by rememberSaveable { mutableStateOf<String?>(null) }
    val design=state.design
    val artworkColors=remember(design.layers,design.backLayers,images.toMap()){
        val refs=(design.layers+design.backLayers.orEmpty()).mapNotNull{it.imageRef}.distinct()
        val counts=mutableMapOf<Int,Int>()
        for(ref in refs){val bitmap=images[ref] ?: continue
            for(y in 0 until 16)for(x in 0 until 16){
                val c=bitmap.getPixel(x*(bitmap.width-1)/15,y*(bitmap.height-1)/15)
                if(android.graphics.Color.alpha(c)<128)continue
                val q=(c and 0x00e0e0e0) or 0xff101010.toInt()
                counts[q]=(counts[q] ?: 0)+1
            }
        }
        counts.entries.sortedByDescending{it.value}.take(8).map{it.key}
    }
    BoxWithConstraints(Modifier.fillMaxSize().imePadding().padding(8.dp)) {
    val toolsHeight = (maxHeight * .29f).coerceIn(56.dp, 212.dp)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            StudioAction("Back", Icons.AutoMirrored.Outlined.ArrowBack, onClick = onClose)
            Text(design.title, Modifier.weight(1f).padding(horizontal = 8.dp),
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            StudioAction("Save", Icons.Outlined.Check, onClick = { finishText(); onSave(state.design) }, modifier = Modifier.guideTarget(StudioGuide.SAVE))
        }
        if (textLayer == null) {
            workspaceActions()
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = !state.back, onClick = { state.side(false) }, label = { Text("Front") })
                FilterChip(selected = state.back, onClick = { state.side(true) }, label = { Text("Rear") }, modifier = Modifier.guideTarget(StudioGuide.REAR))
                IconButton(enabled = state.canUndo, onClick = state::undo) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Undo")
                }
                IconButton(enabled = state.canRedo, onClick = state::redo) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, "Redo")
                }
            }
        } else {
            TextButton(onClick = ::finishText) { Text("Done editing text") }
        }
        val density = LocalDensity.current
        val ratio = (design.dimensions.printWidth / design.dimensions.printHeight).toFloat()
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow),
            contentAlignment = Alignment.Center
        ) {
          val width = minOf(maxWidth, maxHeight * ratio)
          if (width > 0.dp) BoxWithConstraints(Modifier.size(width, width / ratio)
              .clipToBounds().background(Color.White)) {
            Canvas(Modifier.matchParentSize()
                .pointerInput(state,state.back,snap,editingText) {
                    var lastTapTime = 0L
                    var lastTapId: String? = null
                    awaitEachGesture {
                        val down=awaitFirstDown(requireUnconsumed=false)
                        state.select(state.hit(down.position.x/size.width,down.position.y/size.height))
                        val tappedId = state.selectedId
                        var moved = false
                        var released = false
                        var accumulated = Offset.Zero
                        try {
                            do {
                                val event=awaitPointerEvent()
                                if(event.changes.any{it.isConsumed})break
                                released = event.changes.none{it.pressed}
                                val pan=event.calculatePan()
                                val zoom=event.calculateZoom()
                                val rotation=event.calculateRotation()
                                accumulated += pan
                                if (!moved && (accumulated.getDistance() > viewConfiguration.touchSlop ||
                                        kotlin.math.abs(zoom - 1f) > .015f || kotlin.math.abs(rotation) > 2f)) {
                                    if (editingText != null) finishText()
                                    moved = true
                                    state.beginGesture()
                                }
                                if (moved && (pan != Offset.Zero || zoom != 1f || rotation != 0f)) {
                                    state.move(pan.x/size.width,pan.y/size.height)
                                    if(zoom!=1f || rotation!=0f)state.transform(zoom,rotation)
                                    event.changes.forEach{if(it.positionChanged())it.consume()}
                                }
                            }while(event.changes.any{it.pressed})
                        }finally{
                            if(moved && snap && state.selected?.locked==false)state.edit{l->
                                fun near(v:Float,target:Float)=if(kotlin.math.abs(v-target)<.025f)target else v
                                l.copy(x=near(near(near(l.x,0f),(1f-l.width)/2),1f-l.width),y=near(near(near(l.y,0f),(1f-l.height)/2),1f-l.height))
                            }
                            if (moved) state.endGesture()
                            if(released && !moved){
                                val now=android.os.SystemClock.uptimeMillis()
                                if(tappedId!=null && tappedId==lastTapId && now-lastTapTime<=viewConfiguration.doubleTapTimeoutMillis && state.selected?.kind==StudioLayerKind.TEXT && state.selected?.locked==false){
                                    editText(tappedId);lastTapId=null
                                }else{
                                    if(editingText!=tappedId && editingText!=null) finishText()
                                    lastTapId=tappedId;lastTapTime=now
                                }
                            }else lastTapId=null
                        }
                    }
                }) {
                val c=drawContext.canvas.nativeCanvas
                c.save()
                c.scale(size.width/StudioGeometry.points(design.dimensions.printWidth),
                    size.height/StudioGeometry.points(design.dimensions.printHeight))
                StudioLayerRenderer.draw(c,design,images,state.back, editingLayer = textLayer?.id)
                c.restore()
                state.selected?.let{layer->
                    val top=Offset(layer.x*size.width,layer.y*size.height)
                    val extent=Size(layer.width*size.width,layer.height*size.height)
                    rotate(layer.rotation,top+Offset(extent.width/2,extent.height/2)){
                        drawRect(Color(0xff2979ff),top,extent,style=Stroke(2.dp.toPx()))
                    }
                }
            }
            textLayer?.let { layer ->
                val align = when (layer.align) {
                    StudioAlign.LEFT -> TextAlign.Left
                    StudioAlign.CENTER -> TextAlign.Center
                    StudioAlign.RIGHT -> TextAlign.Right
                }
                val color = Color(layer.color)
                val fontSize = with(density) { (maxWidth * layer.fontSize).toSp() }
                BasicTextField(
                    value = layer.text,
                    onValueChange = { value -> if (value.length <= 2_000) state.edit { it.copy(text = value) } },
                    modifier = Modifier.offset(maxWidth * layer.x, maxHeight * layer.y)
                        .size(maxWidth * layer.width, maxHeight * layer.height)
                        .rotate(layer.rotation).clipToBounds().focusRequester(focusRequester)
                        .semantics { contentDescription = "Edit selected card text" },
                    textStyle = TextStyle(
                        color = color.copy(alpha = color.alpha * layer.opacity),
                        fontSize = fontSize, textAlign = align,
                        fontFamily = FontFamily(android.graphics.Typeface.create(layer.font.androidFamily(), android.graphics.Typeface.NORMAL)),
                        fontWeight = if (layer.bold) FontWeight.Bold else FontWeight.Normal,
                        fontStyle = if (layer.italic) FontStyle.Italic else FontStyle.Normal
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions.Default,
                    decorationBox = { input ->
                        Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) { input() }
                    }
                )
            }
          }
        }
        if (textLayer != null) {
            return@Column
        }
        if (state.back) {
            OutlinedButton(onClick = onGenerateTracklist, modifier = Modifier.fillMaxWidth().guideTarget(StudioGuide.TRACKLIST)) {
                Text("Generate tracklist")
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (design.canvaId(state.back) == null) {
                StudioAction("Create in Canva", Icons.Outlined.Edit, onClick = onDesignInCanva, modifier = Modifier.guideTarget(StudioGuide.CANVA))
            } else {
                StudioAction("Edit in Canva", Icons.Outlined.Edit, onClick = onEditInCanva, modifier = Modifier.guideTarget(StudioGuide.CANVA))
                StudioAction("Refresh artwork", Icons.Outlined.Refresh, onClick = onUpdateArtwork, modifier = Modifier.guideTarget(StudioGuide.REFRESH))
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Add", "Layers", "Style", "Background").forEach { tab ->
                if (tab != "Style" || state.selected != null || panel == "Style") {
                    FilterChip(selected = panel == tab, onClick = { panel = if (panel == tab) null else tab },
                        label = { Text(tab) })
                }
            }
        }
        if (panel != null) {
        HorizontalDivider()
        Column(Modifier.fillMaxWidth().heightIn(max = toolsHeight).verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (panel == "Add") {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            OutlinedButton(modifier=Modifier.weight(1f),onClick={state.add(StudioLayerKind.TEXT);panel="Style";editText(state.selectedId)}){Text("+ Text")}
            OutlinedButton(modifier=Modifier.weight(1f),onClick=onImport){Text("+ Image")}
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            OutlinedButton(modifier=Modifier.weight(1f),contentPadding=PaddingValues(4.dp),onClick={state.add(StudioLayerKind.RECTANGLE)}){Text("Shape")}
            OutlinedButton(modifier=Modifier.weight(1f),contentPadding=PaddingValues(4.dp),onClick={state.add(StudioLayerKind.ELLIPSE)}){Text("Circle")}
            OutlinedButton(modifier=Modifier.weight(1f),contentPadding=PaddingValues(4.dp),onClick={state.add(StudioLayerKind.LINE)}){Text("Line")}
            OutlinedButton(modifier=Modifier.weight(1f),contentPadding=PaddingValues(4.dp),onClick={decorations=true}){Text("Symbol")}
        }
        if(decorations)AlertDialog(onDismissRequest={decorations=false},title={Text("Decorative symbols")},text={
            Column {
                listOf(listOf("★","♥","☀","☾"),listOf("♫","♪","✿","✦"),listOf("✓","➜","◆","●"),listOf("☁","⚡","✚","∞")).forEach{symbols->
                    Row {symbols.forEach{symbol->TextButton(onClick={state.decorate(symbol);decorations=false}){Text(symbol,style=MaterialTheme.typography.headlineSmall)}}}
                }
            }
        },confirmButton={TextButton(onClick={decorations=false}){Text("Cancel")}})
        }
        if(panel=="Layers"){
        Text("Layers",style=MaterialTheme.typography.titleMedium)
        for(layer in state.layers.asReversed()) {
            FilterChip(selected=state.selectedId==layer.id,onClick={state.select(layer.id);panel="Style"},
                label={Text((if(layer.locked)"Locked · " else "")+if(layer.kind==StudioLayerKind.TEXT)layer.text.take(45) else layer.kind.name.lowercase())})
        }
        }
        if(panel=="Style" && state.selected==null)Text("Select a layer on the canvas or in Layers.")
        if(panel=="Style")state.selected?.let{layer->
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                OutlinedButton(onClick={state.edit{it.copy(locked=!it.locked)}}){Text(if(layer.locked)"Unlock" else "Lock")}
                OutlinedButton(onClick={state.duplicate()}){Text("Duplicate")}
                OutlinedButton(onClick={state.reorder(1)}){Text("Forward")}
                OutlinedButton(onClick={state.reorder(-1)}){Text("Backward")}
                OutlinedButton(enabled=!layer.locked,onClick={state.remove()}){Text("Delete")}
            }
            if(!layer.locked) {
                Row(Modifier.horizontalScroll(rememberScrollState())){
                    TextButton(onClick={state.edit{it.copy(x=0f)}}){Text("Left")}
                    TextButton(onClick={state.edit{it.copy(x=(1f-it.width)/2)}}){Text("Centre")}
                    TextButton(onClick={state.edit{it.copy(x=1f-it.width)}}){Text("Right")}
                    TextButton(onClick={state.edit{it.copy(y=0f)}}){Text("Top")}
                    TextButton(onClick={state.edit{it.copy(y=(1f-it.height)/2)}}){Text("Middle")}
                    TextButton(onClick={state.edit{it.copy(y=1f-it.height)}}){Text("Bottom")}
                }
                if(layer.kind==StudioLayerKind.TEXT){
                    TextButton(onClick={editText(layer.id)}){Text("Edit text on canvas")}
                    Row(Modifier.horizontalScroll(rememberScrollState())){
                        StudioFont.values().forEach{font->FilterChip(selected=layer.font==font,onClick={state.edit{it.copy(font=font)}},label={Text(font.name.lowercase())})}
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        FilterChip(selected=layer.bold,onClick={state.edit{it.copy(bold=!it.bold)}},label={Text("Bold")})
                        FilterChip(selected=layer.italic,onClick={state.edit{it.copy(italic=!it.italic)}},label={Text("Italic")})
                    }
                    StudioSlider("Font size",layer.fontSize,.025f..0.4f){v->state.edit{it.copy(fontSize=v)}}
                    Row {StudioAlign.values().forEach{a->FilterChip(selected=layer.align==a,onClick={state.edit{it.copy(align=a)}},label={Text(a.name.lowercase())})}}
                }
                if(layer.kind==StudioLayerKind.IMAGE){
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        FilterChip(selected=!layer.crop,onClick={state.edit{it.copy(crop=false)}},label={Text("Fit image")})
                        FilterChip(selected=layer.crop,onClick={state.edit{it.copy(crop=true)}},label={Text("Fill frame")})
                    }
                    val source = layer.imageRef?.let(images::get)
                    TextButton(enabled=source!=null && !layer.locked,onClick={
                        if (source!=null) state.fitImageFrame(source.width.toDouble() / source.height)
                    }){Text("Fit frame to image")}
                    StudioSlider("Image zoom",layer.zoom,1f..3f){v->state.edit{it.copy(zoom=v)}}
                    StudioSlider("Image horizontal",layer.panX,-1f..1f){v->state.edit{it.copy(panX=v)}}
                    StudioSlider("Image vertical",layer.panY,-1f..1f){v->state.edit{it.copy(panY=v)}}
                } else StudioColors(layer.color,artworkColors){v->state.edit{it.copy(color=v)}}
                StudioSlider("Opacity",layer.opacity,0f..1f){v->state.edit{it.copy(opacity=v)}}
            }
        }
        if(panel=="Background"){
        val style=design.style(state.back)
        Text(if(state.back)"Rear background" else "Front background",style=MaterialTheme.typography.titleMedium)
        StudioColors(style.color,artworkColors){v->state.background{it.copy(color=v)}}
        FilterChip(selected=style.end!=null,onClick={state.background{it.copy(end=if(it.end==null)0xff243256.toInt() else null)}},label={Text("Gradient background")})
        style.end?.let{end->
            Text("Gradient end colour")
            StudioColors(end,artworkColors){v->state.background{it.copy(end=v)}}
            StudioSlider("Gradient direction",style.angle,0f..360f){v->state.background{it.copy(angle=v)}}
        }
        }
        }
        }
    }
    }
}
@Composable
internal fun StudioAction(label: String, icon: ImageVector, onClick: () -> Unit, enabled: Boolean = true, modifier: Modifier = Modifier) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier, contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, maxLines = 1)
    }
}

@Composable private fun StudioSlider(label:String,value:Float,range:ClosedFloatingPointRange<Float>,change:(Float)->Unit){
    Text(label,style=MaterialTheme.typography.bodySmall)
    Slider(value=value.coerceIn(range.start,range.endInclusive),onValueChange=change,valueRange=range)
}
@Composable private fun StudioColors(selected:Int,artworkColors:List<Int>,change:(Int)->Unit){
    var custom by remember{mutableStateOf(false)}
    val colors=listOf(0xff24232a,0xffffffff,0xffffda75,0xfff58a78,0xffbcddd3,0xff243256,0xff183e38,0xffe99aaf).map{it.toInt()}
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
        colors.forEach{c->FilterChip(selected=c==selected,onClick={change(c)},label={Box(Modifier.size(18.dp).background(Color(c)))})}
        OutlinedButton(onClick={custom=true}){Text("Custom") }
    }
    if(artworkColors.isNotEmpty()){
        Text("Colours from artwork",style=MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
            artworkColors.forEach{c->FilterChip(selected=c==selected,onClick={change(c)},label={Box(Modifier.size(18.dp).background(Color(c)))})}
        }
    }
    if(custom){
        var hex by remember{mutableStateOf(String.format(java.util.Locale.ROOT,"%06X",selected and 0xffffff))}
        val parsed=hex.trim().removePrefix("#").takeIf{it.length==6}?.toIntOrNull(16)?.takeIf{it in 0..0xffffff}
        AlertDialog(onDismissRequest={custom=false},title={Text("Custom colour")},text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Box(Modifier.fillMaxWidth().height(44.dp).background(Color((parsed ?: (selected and 0xffffff)) or 0xff000000.toInt())))
                OutlinedTextField(hex,{hex=it},label={Text("Hex colour (RRGGBB)")},singleLine=true,isError=parsed==null)
                for((label,shift) in listOf("Red" to 16,"Green" to 8,"Blue" to 0)){
                    val rgb=parsed ?: (selected and 0xffffff)
                    Text("$label: "+((rgb shr shift) and 255))
                    Slider(value=((rgb shr shift) and 255).toFloat(),valueRange=0f..255f,onValueChange={v->
                        val next=(rgb and (255 shl shift).inv()) or (v.toInt() shl shift)
                        hex=String.format(java.util.Locale.ROOT,"%06X",next)
                    })
                }
            }
        },confirmButton={TextButton(enabled=parsed!=null,onClick={parsed?.let{change(it or 0xff000000.toInt())};custom=false}){Text("Apply")}},
        dismissButton={TextButton(onClick={custom=false}){Text("Cancel")}})
    }
}
