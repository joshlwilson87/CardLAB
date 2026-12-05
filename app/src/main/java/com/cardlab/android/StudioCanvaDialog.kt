package com.cardlab.android

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.runtime.saveable.rememberSaveable
import okhttp3.HttpUrl.Companion.toHttpUrl

@Composable
fun StudioCanvaDialog(design:StudioDesign,back:Boolean,store:StudioStore,onChange:(StudioDesign)->Unit,onClose:()->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var activeProfile by remember { mutableStateOf<StudioCanvaConnection.Settings?>(null) }
    var endpoint by remember{mutableStateOf("")}
    var session by remember{mutableStateOf("")}
    var ticket by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf("")}
    var replace by remember{mutableStateOf(false)}
    var advanced by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf("") }
    var connected by remember { mutableStateOf<Boolean?>(null) }
    var attempt by rememberSaveable { mutableStateOf<String?>(null) }
    var manualConnection by rememberSaveable { mutableStateOf(false) }
    val linkedDesign = design.canvaId(back)
    var exportJobId by rememberSaveable(design.id, back, linkedDesign) { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var exporting by remember { mutableStateOf(false) }
    var manual by remember{mutableStateOf(false)}
    val manualPicker=androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()){uri->
        if(uri!=null && !busy){
            busy=true
            scope.launch{
                try{
                    val ref=store.importImage(uri,design.dimensions)
                    val layers=listOf(StudioLayer(kind=StudioLayerKind.IMAGE,x=0f,y=0f,width=1f,height=1f,imageRef=ref,crop=false))
                    onChange(if(back)design.copy(backLayers=layers) else design.copy(layers=layers))
                    message="Manual artwork imported. Undo restores previous layers."
                }catch(e:CancellationException){throw e}catch(e:Exception){message="Cannot import artwork. Check image proportions and file size."}finally{busy=false}
            }
        }
    }
    val connection=remember{StudioCanvaConnection(context)}
    LaunchedEffect(Unit){
        try{
            val saved=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){connection.load()}
            if(saved!=null && activeProfile==null) activeProfile=saved
        }catch(e:CancellationException){throw e}catch(e:Exception){message="Saved connection unavailable. Enter credentials again."}
    }
    LaunchedEffect(activeProfile, linkedDesign) {
        val saved = activeProfile
        if (saved != null) {
            try {
                connected = CanvaGateway(saved.endpoint, { saved.session }).connected()
                if (linkedDesign != null && exportJobId == null) {
                    exportJobId = withContext(Dispatchers.IO) {
                        connection.exportCheckpoint(saved, linkedDesign).load()
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: CanvaGatewayError) { if (error.code == 401) message = "Gateway session expired. Import a new connection profile." }
            catch (_: Exception) { message = "Gateway status unavailable. Check the connection and try again." }
        }
    }
    LaunchedEffect(attempt, activeProfile) {
        val pending = attempt ?: return@LaunchedEffect
        val saved = activeProfile ?: return@LaunchedEffect
        try {
            val gateway = CanvaGateway(saved.endpoint, { saved.session })
            repeat(120) {
                if (gateway.claimAuthorization(pending)) {
                    connected = true
                    message = "Canva connected."
                    return@LaunchedEffect
                }
                delay(5_000)
            }
            message = "Canva authorization timed out. Start Connect Canva again."
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: CanvaGatewayError) {
            message = if (error.code == 401) "Gateway session expired. Import a new connection profile."
                else "Canva authorization could not be confirmed. Start Connect Canva again."
        } catch (_: Exception) { message = "Gateway unavailable. Start Connect Canva again when connected." }
        finally { if (attempt == pending) attempt = null }
    }
    suspend fun saveCheckpoint(id: String?) {
        val designId = linkedDesign ?: return
        val saved = activeProfile ?: return
        withContext(Dispatchers.IO) {
            val storage = connection.exportCheckpoint(saved, designId)
            if (id == null) storage.clear() else storage.save(id)
        }
        exportJobId = id
    }
    fun open(url:String){
        val parsed=url.toHttpUrl()
        require(parsed.isHttps && parsed.host=="www.canva.com" && parsed.username.isEmpty() && parsed.password.isEmpty())
        context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(parsed.toString())))
    }
    fun run(action:suspend (CanvaGateway)->Unit){
        if(busy)return
        val saved = activeProfile ?: return
        busy=true;message=""
        running = scope.launch{
            try{action(CanvaGateway(saved.endpoint,{saved.session}))}
            catch(e:CancellationException){throw e}
            catch(_:CanvaExportFailed){runCatching { saveCheckpoint(null) };message="Canva could not export this design. You can start a new export."}
            catch(error:CanvaGatewayError){message=when(error.code) {
                401 -> "Gateway session expired. Import a new connection profile."
                404 -> "This linked design or export is unavailable. Check the gateway or start a fresh export."
                else -> "The Canva gateway could not complete this operation."
            }}
            catch(e:Exception){message="Canva operation failed. Check connection settings and try again."}
            finally{busy=false;exporting=false}
        }
    }
    fun saveProfile(settings: StudioCanvaConnection.Settings) {
        busy=true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { connection.save(settings) }
                attempt=null;exportJobId=null;connected=null;manualConnection=false
                activeProfile=settings
                endpoint="";session="";profile="";advanced=false
                message="Profile saved. Connect Canva to authorize this gateway."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { message="Could not save the connection profile." }
            finally { busy=false }
        }
    }
    AlertDialog(onDismissRequest={if(!busy)onClose()},title={Text(if(back)"Canva · rear cover" else "Canva · front cover")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            val pixels=CanvaGeometry.pixels(design.dimensions)
            Text("Manual Canva workflow")
            Text("Create a custom design: ${pixels.width} × ${pixels.height} px. Export one page as PNG, including the cutting allowance.")
            OutlinedButton(enabled=!busy,onClick={
                try{open("https://www.canva.com/")}catch(e:Exception){message="Cannot open Canva"}
            }){Text("Open Canva")}
            OutlinedButton(enabled=!busy,onClick={manual=true}){Text("Import finished PNG")}
            HorizontalDivider()
            val ready=!busy && activeProfile!=null
            TextButton(enabled=!busy,onClick={advanced=!advanced}){Text(if(advanced)"Hide connection settings" else "Connected Canva settings")}
            if(advanced){
            Text("Import the connection profile from your gateway operator once.")
            OutlinedTextField(profile,{profile=it.take(4096)},label={Text("Connection profile")},singleLine=true,
                visualTransformation=PasswordVisualTransformation(),enabled=!busy)
            TextButton(enabled=!busy && profile.isNotBlank(),onClick={
                try { saveProfile(StudioCanvaConnection.importProfile(profile.trim())) }
                catch (_: Exception) { message="This connection profile is invalid." }
            }){Text("Import profile")}
            Text("Manual gateway settings")
            OutlinedTextField(endpoint,{endpoint=it},label={Text("HTTPS gateway")},singleLine=true,enabled=!busy)
            OutlinedTextField(session,{session=it},label={Text("Gateway session")},singleLine=true,visualTransformation=PasswordVisualTransformation(),enabled=!busy)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                TextButton(enabled=!busy && endpoint.isNotBlank() && session.isNotBlank(),onClick={
                    saveProfile(StudioCanvaConnection.Settings(endpoint.trim(),session.trim()))
                }){Text("Save connection")}
                TextButton(enabled=!busy,onClick={
                    scope.launch{
                        try{kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){connection.clear()};activeProfile=null;endpoint="";session="";ticket="";attempt=null;manualConnection=false;connected=null;exportJobId=null;message="Local connection removed"}
                        catch(e:CancellationException){throw e}catch(e:Exception){message="Could not remove saved connection"}
                    }
                }){Text("Forget")}
            }
            }
            if (ready) {
                OutlinedButton(enabled=attempt==null,onClick={run{
                    val request=java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                        ByteArray(32).also { bytes -> java.security.SecureRandom().nextBytes(bytes) })
                    val authorization=it.beginAuthorization(request)
                    open(authorization.url)
                    manualConnection=!authorization.automatic
                    if (authorization.automatic) {
                        attempt=request
                        message="Finish authorization in your browser, then return to CardLAB."
                    } else message="This gateway uses a manual ticket. Return with the browser ticket."
                }}){Text(if (connected == true) "Reconnect Canva" else "Connect Canva")}
                if (attempt != null) TextButton(onClick={attempt=null;message="Canva authorization paused."}){Text("Cancel connection")}
                if (manualConnection) {
                    OutlinedTextField(ticket,{ticket=it},label={Text("Connection ticket")},singleLine=true,
                        visualTransformation=PasswordVisualTransformation())
                    OutlinedButton(enabled=ticket.isNotBlank(),onClick={run{
                        it.completeAuthorization(ticket.trim());ticket="";connected=true;manualConnection=false;message="Canva connected."
                    }}){Text("Complete connection")}
                }
            }
            if(ready || design.canvaId(back)!=null){
            HorizontalDivider()
            if(design.canvaId(back)==null){
                Button(enabled=ready && connected != false,onClick={run{
                    val created=it.create(design.title+if(back)" · rear" else " · front",design.dimensions)
                    onChange(design.linkCanva(back,created.id,created.editUrl))
                    open(created.editUrl)
                }}){Text("Create sized design")}
            }else{
                OutlinedButton(enabled=!busy && design.canvaUrl(back)!=null,onClick={try{open(design.canvaUrl(back)!!)}catch(e:Exception){message="Cannot open Canva editor"}}){Text("Open Canva design")}
                Button(enabled=ready && connected != false,onClick={replace=true}){Text(if(exportJobId == null) "Retrieve artwork" else "Resume export")}
                if (exportJobId != null) TextButton(enabled=ready,onClick={run{saveCheckpoint(null);message="Ready to start a fresh export."}}){Text("Discard export checkpoint")}
            }
            }
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(exporting)TextButton(onClick={running?.cancel();message="Export paused. Resume to continue checking it."}){Text("Pause export")}
            if(message.isNotEmpty())Text(message)
        }
    },confirmButton={TextButton(enabled=!busy,onClick=onClose){Text("Done")}})
    if(manual)AlertDialog(onDismissRequest={manual=false},title={Text("Replace selected cover?")},text={Text("Choose a PNG exported from Canva. Undo restores the previous layers.")},
        confirmButton={TextButton(onClick={manual=false;manualPicker.launch("image/png")}){Text("Choose PNG")}},dismissButton={TextButton(onClick={manual=false}){Text("Cancel")}})
    if(replace)AlertDialog(onDismissRequest={replace=false},title={Text(if(back)"Replace rear layers?" else "Replace front layers?")},text={Text("The exported Canva image replaces the selected side's artwork. Undo restores the previous layers.")},
        confirmButton={TextButton(onClick={replace=false;run{
            exporting = true
            val job = exportJobId ?: it.startExport(requireNotNull(linkedDesign)).also { id -> saveCheckpoint(id) }
            val download = it.awaitExport(job) { status -> message = status }
            message = "Downloading Canva artwork…"
            val bytes=it.download(download,design.dimensions)
            val ref=store.importCanvaPng(bytes)
            val layers=listOf(StudioLayer(kind=StudioLayerKind.IMAGE,x=0f,y=0f,width=1f,height=1f,imageRef=ref,crop=false))
            onChange(if(back)design.copy(backLayers=layers) else design.copy(layers=layers))
            saveCheckpoint(null)
            message="Artwork imported"
        }}){Text("Import")}},dismissButton={TextButton(onClick={replace=false}){Text("Cancel")}})
}
