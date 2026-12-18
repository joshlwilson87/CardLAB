package com.cardlab.android

import com.cardlab.android.tutorial.StudioGuide
import com.cardlab.android.tutorial.guideTarget

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun StudioDimensionsDialog(initial:CardDimensions,onDismiss:()->Unit,onApply:(CardDimensions)->Unit) {
    var width by remember { mutableStateOf(initial.width.toString()) }
    var height by remember { mutableStateOf(initial.height.toString()) }
    var clearance by remember { mutableStateOf(initial.clearance.toString()) }
    var radius by remember { mutableStateOf(initial.cornerRadius.toString()) }
    var bleed by remember { mutableStateOf(initial.bleed.toString()) }
    val context=androidx.compose.ui.platform.LocalContext.current
    val prefs=remember{context.getSharedPreferences("studio_dimensions",android.content.Context.MODE_PRIVATE)}
    var presets by remember{mutableStateOf(prefs.all.keys.sorted())}
    var presetName by remember{mutableStateOf("")}
    val candidate=runCatching {
        CardDimensions(width.toDouble(),height.toDouble(),clearance.toDouble(),radius.toDouble(),bleed.toDouble())
            .also{StudioGeometry.pack(listOf(it))}
    }.getOrNull()
    AlertDialog(onDismissRequest=onDismiss,title={Text("Card dimensions")},text={
        Column(Modifier.heightIn(max=460.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text("Measure the physical blank card in millimetres.")
            OutlinedTextField(width,{width=it},label={Text("Width (mm)")},singleLine=true)
            OutlinedTextField(height,{height=it},label={Text("Height (mm)")},singleLine=true)
            OutlinedTextField(clearance,{clearance=it},label={Text("Edge clearance (mm)")},singleLine=true)
            OutlinedTextField(radius,{radius=it},label={Text("Card corner radius (mm)")},singleLine=true)
            OutlinedTextField(bleed,{bleed=it},label={Text("Cutting allowance (mm)")},singleLine=true)
            if(candidate==null) Text("Enter valid dimensions that fit the printable A4 area.",color=MaterialTheme.colorScheme.error)
            else {
                fun mm(v:Double)=String.format(java.util.Locale.ROOT,"%.2f",v)
                Text("Finished sticker: ${mm(candidate.trimWidth)} × ${mm(candidate.trimHeight)} mm")
                Text("Printed artwork: ${mm(candidate.printWidth)} × ${mm(candidate.printHeight)} mm")
            }
            Text("Saved card sizes",style=MaterialTheme.typography.titleMedium)
            presets.forEach { name ->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                    TextButton(onClick={prefs.getString(name,null)?.split(",")?.takeIf{it.size==5}?.let{v->width=v[0];height=v[1];clearance=v[2];radius=v[3];bleed=v[4]}}){Text(name)}
                    TextButton(onClick={prefs.edit().remove(name).apply();presets=prefs.all.keys.sorted()}){Text("Remove")}
                }
            }
            OutlinedTextField(presetName,{presetName=it},label={Text("Preset name")},singleLine=true)
            TextButton(enabled=candidate!=null && presetName.isNotBlank(),onClick={candidate?.let{d->prefs.edit().putString(presetName.trim(),listOf(d.width,d.height,d.clearance,d.cornerRadius,d.bleed).joinToString(",")).apply();presets=prefs.all.keys.sorted();presetName=""}}){Text("Save current dimensions as preset")}
            TextButton(onClick={width="54.0";height="85.6";clearance="0.8";radius="3.0";bleed="1.0"}){Text("Restore standard card")}
        }
    },confirmButton={TextButton(enabled=candidate!=null,onClick={candidate?.let(onApply)}){Text("Apply")}},
        dismissButton={TextButton(onClick=onDismiss){Text("Cancel")}})
}

@Composable
fun StudioProjectLibrary(projects:List<StudioDesign>,onNew:()->Unit,onOpen:(StudioDesign)->Unit,
    onDuplicate:(StudioDesign)->Unit,onDelete:(StudioDesign)->Unit,onPrint:()->Unit,
    onTemplates:()->Unit,onCleanup:()->Unit,images:Map<String,android.graphics.Bitmap>,
    onRename:(StudioDesign,String)->Unit,modifier:Modifier=Modifier,queued:Int=0) {
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var deleting by remember{mutableStateOf<StudioDesign?>(null)}
    var renaming by remember{mutableStateOf<StudioDesign?>(null)}
    var options by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=16.dp, vertical=8.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp)){
        ActionTile("New label", "Start with a blank design", Lavender, onNew, Modifier.fillMaxWidth().guideTarget(StudioGuide.SELECT + ".new"), compact = true)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick=onPrint, modifier=Modifier.weight(1f)) {
                Text(if (queued == 0) "Print queue" else "Queue · $queued")
            }
            Box {
                TextButton(onClick={options=true}) { Text("More options") }
                DropdownMenu(expanded=options,onDismissRequest={options=false}) {
                    DropdownMenuItem(text={Text("New label from template")},onClick={options=false;onTemplates()})
                    DropdownMenuItem(text={Text("Clean unused artwork")},onClick={options=false;onCleanup()})
                }
            }
        }
        Text("Saved designs", style=MaterialTheme.typography.titleLarge)
        OutlinedTextField(query,{query=it},label={Text("Search saved designs")},singleLine=true,modifier=Modifier.fillMaxWidth())
        if(projects.isEmpty())Text("Your saved designs will appear here.")
        for(project in projects.filter{it.title.contains(query,ignoreCase=true)}){
            var projectOptions by remember(project.id) { mutableStateOf(false) }
            Card(Modifier.fillMaxWidth()){
                Column(Modifier.padding(12.dp)){
                    Row(horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                        Canvas(Modifier.width(64.dp).aspectRatio((project.dimensions.printWidth/project.dimensions.printHeight).toFloat())){
                            val canvas=drawContext.canvas.nativeCanvas
                            canvas.save()
                            canvas.clipRect(0f,0f,size.width,size.height)
                            canvas.scale(size.width/StudioGeometry.points(project.dimensions.printWidth),size.height/StudioGeometry.points(project.dimensions.printHeight))
                            StudioLayerRenderer.draw(canvas,project,images,false)
                            canvas.restore()
                        }
                        Column(Modifier.weight(1f)){
                            Text(project.title,style=MaterialTheme.typography.titleMedium)
                            Text("${project.dimensions.width} × ${project.dimensions.height} mm")
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        Button(onClick={onOpen(project)}, modifier=Modifier.guideTarget(StudioGuide.SELECT + "." + project.id)){Text("Edit")}
                        Box {
                            TextButton(onClick={projectOptions=true}){Text("More")}
                            DropdownMenu(expanded=projectOptions,onDismissRequest={projectOptions=false}) {
                                DropdownMenuItem(text={Text("Rename")},onClick={projectOptions=false;renaming=project})
                                DropdownMenuItem(text={Text("Duplicate")},onClick={projectOptions=false;onDuplicate(project)})
                                DropdownMenuItem(text={Text("Delete")},onClick={projectOptions=false;deleting=project})
                            }
                        }
                    }
                }
            }
        }
    }
    renaming?.let{project->
        var title by remember(project.id){mutableStateOf(project.title)}
        AlertDialog(onDismissRequest={renaming=null},title={Text("Rename design")},text={OutlinedTextField(title,{title=it},singleLine=true)},confirmButton={TextButton(enabled=title.isNotBlank(),onClick={onRename(project,title.trim());renaming=null}){Text("Save")}},dismissButton={TextButton(onClick={renaming=null}){Text("Cancel")}})
    }
    deleting?.let{project->AlertDialog(onDismissRequest={deleting=null},title={Text("Delete design?")},
        text={Text(project.title)},confirmButton={TextButton(onClick={onDelete(project);deleting=null}){Text("Delete")}},
        dismissButton={TextButton(onClick={deleting=null}){Text("Cancel")}})}
}

@Composable
fun StudioQueueScreen(queue:List<StudioPrintItem>,onChange:(List<StudioPrintItem>)->Unit,
    onExport:()->Unit,onClose:()->Unit,busy:Boolean=false,images:Map<String,android.graphics.Bitmap> = emptyMap(),onDownload:()->Unit = {}) {
    val count=queue.sumOf{it.copies}
    val stickers=remember(queue){queue.flatMap{item->List(item.copies){item}}}
    val layout=remember(queue){runCatching{StudioGeometry.pack(queue.flatMap{item->List(item.copies){item.design.dimensions}})}}
    val pages=layout.getOrNull()?.lastOrNull()?.page?.plus(1)?:0
    var previewPage by remember(queue){mutableStateOf(0)}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp)){
        TextButton(onClick=onClose){Text("Back")}
        Text("Print queue",style=MaterialTheme.typography.headlineMedium)
        Text("$count stickers · $pages A4 sheets")
        if(pages>0){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                TextButton(enabled=previewPage>0,onClick={previewPage--}){Text("Previous")}
                Text("Sheet ${previewPage+1} of $pages")
                TextButton(enabled=previewPage+1<pages,onClick={previewPage++}){Text("Next")}
            }
            Canvas(Modifier.fillMaxWidth().aspectRatio(210f/297f)){
                val scale=size.width/210f
                drawRect(Color.White)
                layout.getOrNull().orEmpty().filter{it.page==previewPage}.forEach{p->
                    val pos=Offset(p.x.toFloat()*scale,p.y.toFloat()*scale)
                    val extent=Size(p.width.toFloat()*scale,p.height.toFloat()*scale)
                    val item=stickers[p.index]
                    val canvas=drawContext.canvas.nativeCanvas
                    canvas.save()
                    canvas.translate(pos.x,pos.y)
                    if(p.rotated){canvas.translate(extent.width,0f);canvas.rotate(90f)}
                    val factor=scale*25.4f/72f
                    canvas.scale(factor,factor)
                    StudioLayerRenderer.draw(canvas,item.design,images,item.back)
                    canvas.restore()
                }
                drawLine(Color.DarkGray,Offset(10f*scale,290f*scale),Offset(60f*scale,290f*scale),strokeWidth=1f)
                drawRect(Color.Gray,style=Stroke(1f))
            }
            Text("Print preview · artwork loads as available",style=MaterialTheme.typography.bodySmall)
        }
        if(layout.isFailure)Text("A design does not fit the printable area.",color=MaterialTheme.colorScheme.error)
        queue.forEachIndexed{index,item->
            Card(Modifier.fillMaxWidth()){
                Column(Modifier.padding(12.dp)){
                    Text(item.design.title,style=MaterialTheme.typography.titleMedium)
                    Text(if(item.back)"Rear cover" else "Front cover")
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        OutlinedButton(enabled=!busy && item.copies>1,onClick={onChange(queue.mapIndexed{i,v->if(i==index)v.copy(copies=v.copies-1)else v})}){Text("−")}
                        Text("${item.copies} copies",modifier=Modifier.padding(top=12.dp))
                        OutlinedButton(enabled=!busy && item.copies<100 && count<200,onClick={onChange(queue.mapIndexed{i,v->if(i==index)v.copy(copies=v.copies+1)else v})}){Text("+")}
                    }
                    TextButton(enabled=!busy,onClick={onChange(queue.filterIndexed{i,_->i!=index})}){Text("Remove")}
                }
            }
        }
        Text("Print at actual size (100%). Check the 50 mm calibration line before cutting.")
        Button(enabled=!busy && count in 1..200 && layout.isSuccess,onClick=onDownload,modifier=Modifier.fillMaxWidth().guideTarget(StudioGuide.EXPORT)){Text("Download PDF")}
        Button(enabled=!busy && count in 1..200 && layout.isSuccess,onClick=onExport,modifier=Modifier.fillMaxWidth()){
            Text(if(busy)"Preparing PDF…" else "Share PDF")
        }
    }
}
