package com.cardlab.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import coil.compose.AsyncImage

data class WriteEntry(val title:String,val id:String?,val time:Long,val method:String,val payloadFingerprint:String?=null)

@Composable fun PlaylistRow(p:Playlist,onClick:(()->Unit)? = null) {
 Card(modifier=Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clickable(onClick=onClick))) {
  Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
   if(p.artwork!=null) AsyncImage(model=p.artwork,contentDescription=null,modifier=Modifier.size(48.dp)) else Surface(color=Butter,shape=RoundedCornerShape(10.dp),modifier=Modifier.size(48.dp)){Box(contentAlignment=Alignment.Center){Text("♫",color=Ink,style=MaterialTheme.typography.titleLarge)}}
   Column(Modifier.weight(1f)){Text(p.title,style=MaterialTheme.typography.titleMedium);p.seconds?.let{Text(if(it<60) "$it sec" else "${it/60} min ${it%60} sec",style=MaterialTheme.typography.bodySmall)}}
  }
 }
}
@Composable fun ScanPanel(mode:String,title:String,status:String,busy:Boolean,verified:Boolean,diagnostics:String?,count:Int,available:Boolean,enabled:Boolean,retryRequired:Boolean,enableNfc:()->Unit,scanDestination:()->Unit,retry:()->Unit,another:()->Unit,choose:()->Unit,finish:()->Unit,discardRecovery:(()->Unit)? = null) {
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(16.dp)) {
  val maintenance = mode == "format" || mode == "reset"
  Text(when(mode){"source","sourceRead"->"Copy a card · Step 1 of 2";"inspect"->"Read a card";"format"->"Format card";"reset"->"Reset reusable card";else->"Write card"},style=MaterialTheme.typography.titleLarge)
  Text(title)
  Surface(color=if(verified||mode=="inspect") Mint else if(mode=="source"||mode=="sourceRead") Color(0xFFF6B5A8) else Butter,shape=RoundedCornerShape(24.dp),modifier=Modifier.fillMaxWidth()) {
   Canvas(Modifier.fillMaxWidth().height(220.dp).padding(24.dp)) {
    val w=size.width;val h=size.height;val u=minOf(w,h)/160f;val x=w/2-80*u;val y=h/2-80*u
    fun pt(a:Float,b:Float)=Offset(x+a*u,y+b*u)
    drawCircle(if(verified) Color(0xFF83C6B5) else Cream,65*u,pt(80f,80f))
    if(!verified && mode=="write") {drawRoundRect(Ink,pt(30f,15f),Size(65*u,130*u),CornerRadius(10*u));drawRoundRect(Cream,pt(36f,23f),Size(53*u,112*u),CornerRadius(6*u))}
    val cx=if(!verified&&mode=="write") 78f else 52f
    drawRoundRect(if(verified) Cream else Coral,pt(cx,38f),Size(58*u,85*u),CornerRadius(7*u))
    if(verified){drawLine(Color(0xFF397D69),pt(65f,78f),pt(78f,91f),7*u,StrokeCap.Round);drawLine(Color(0xFF397D69),pt(78f,91f),pt(99f,63f),7*u,StrokeCap.Round)}else{drawLine(Ink,pt(cx+18,60f),pt(cx+38,80f),4*u,StrokeCap.Round);drawLine(Ink,pt(cx+38,80f),pt(cx+18,100f),4*u,StrokeCap.Round)}
   }
  }
  Text(if(verified) (if(maintenance) "Complete and verified" else "Written and verified") else if(diagnostics!=null) "Card detected" else if(busy) "Checking card…" else if(retryRequired) "Scan paused" else if(mode=="sourceRead") "Source card read" else if(mode=="source") "Scan your original" else if(mode=="inspect" || maintenance) "Scan your card" else "Ready to write!",style=MaterialTheme.typography.headlineMedium)
  Text(status)
  if (diagnostics != null) {
   var expanded by androidx.compose.runtime.remember(diagnostics) { androidx.compose.runtime.mutableStateOf(false) }
   OutlinedButton(onClick={expanded=!expanded}){Text(if(expanded) "Hide technical details" else "Technical details")}
   if (expanded) Text(diagnostics, style=MaterialTheme.typography.bodySmall)
  }
  if(count>0) Text("$count distinct cards verified this session")
  if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
  if(!available) Text("NFC unavailable on this phone") else if(!enabled) Button(onClick=enableNfc){Text("Enable NFC")}
  if(mode=="sourceRead" && enabled && !busy) Button(onClick=scanDestination,modifier=Modifier.fillMaxWidth()){Text("Scan destination")}
  if(retryRequired && enabled && !busy) Button(onClick=retry,modifier=Modifier.fillMaxWidth()){Text("Try again")}
  if (verified && maintenance) Button(onClick=choose,modifier=Modifier.fillMaxWidth()){Text("Choose a playlist to write")}
  if(verified && !maintenance){Button(onClick=another,modifier=Modifier.fillMaxWidth()){Text("Write another copy")};OutlinedButton(onClick=choose,modifier=Modifier.fillMaxWidth()){Text("Choose another playlist")}}
  if (discardRecovery != null && retryRequired && !busy) {
   var confirmDiscard by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
   TextButton(onClick={confirmDiscard=true}){Text("Discard saved recovery")}
   if (confirmDiscard) AlertDialog(onDismissRequest={confirmDiscard=false},
    title={Text("Discard this saved recovery?")},
    text={Text("Discarding leaves the card as it is and may prevent recovery of its destination record.")},
    confirmButton={TextButton(onClick={confirmDiscard=false;discardRecovery()}){Text("Discard recovery")}},
    dismissButton={TextButton(onClick={confirmDiscard=false}){Text("Keep recovery")}})
  }
  OutlinedButton(onClick=finish,enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(if(verified||diagnostics!=null)"Done" else "Finish / cancel")}
 }
}

@Composable
internal fun ReadCardResult(
    result: ScannedContent,
    lookingUp: Boolean,
    connected: Boolean,
    onView: () -> Unit,
    onCopy: () -> Unit,
    onWrite: () -> Unit,
    onDesign: () -> Unit,
    onAgain: () -> Unit,
    onExit: () -> Unit
) {
    var details by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Read a card", style = MaterialTheme.typography.titleLarge)
        val playlist = result.playlist
        if (playlist == null) Text(result.type, style = MaterialTheme.typography.headlineMedium)
        else {
            PlaylistRow(playlist)
            Text(result.type)
        }
        Text(result.source, style = MaterialTheme.typography.bodyMedium)
        if (result.cached) Text("Saved information", style = MaterialTheme.typography.bodySmall)
        if (result.knownGeneric) Text("Reusable card previously written by CardLAB")
        else if (result.card.legacy) Text("Legacy-compatible card · read only")
        if (lookingUp) {
            Text("Checking Yoto for artwork and tracks…")
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else if (playlist == null && result.card.yotoLink) {
            Text(if (!connected) "Connect to Yoto to look up supported content."
                else if (result.card.parameterized) "This can contain podcast or other linked content. CardLAB cannot verify its title from the link."
                else "This link could not be matched to content available to your account.")
        }
        if (result.chapters.isNotEmpty()) {
            Text("Chapters", style = MaterialTheme.typography.titleMedium)
            result.chapters.forEach { Text(it) }
        }
        if (result.libraryMatch) Button(onClick = onView, modifier = Modifier.fillMaxWidth()) { Text("View playlist") }
        if (result.card.yotoLink && (result.libraryMatch || result.knownGeneric || result.card.parameterized)) {
            OutlinedButton(onClick = onCopy, modifier = Modifier.fillMaxWidth()) { Text("Copy personal content") }
        }
        if (playlist != null) OutlinedButton(onClick = onDesign, modifier = Modifier.fillMaxWidth()) { Text("Design a label") }
        if (result.card.hardwareWritable && (!result.protectedDonor && result.card.blank || result.knownGeneric)) {
            OutlinedButton(onClick = onWrite, modifier = Modifier.fillMaxWidth()) { Text("Choose new content") }
        }
        TextButton(onClick = { details = !details }) { Text(if (details) "Hide technical details" else "Technical details") }
        if (details) Text(result.diagnostics, style = MaterialTheme.typography.bodySmall)
        Button(onClick = onAgain, modifier = Modifier.fillMaxWidth()) { Text("Scan another card") }
        OutlinedButton(onClick = onExit, modifier = Modifier.fillMaxWidth()) { Text("Done") }
    }
}
