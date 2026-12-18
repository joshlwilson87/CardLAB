package com.cardlab.android

import com.cardlab.android.tutorial.*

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

enum class StudioCanvaEntry { Design, Edit, Update, Settings }

@Composable
fun StudioCanvaDialog(
    design: StudioDesign, back: Boolean, store: StudioStore, playlist: Playlist?,
    loadCover: suspend (String) -> android.graphics.Bitmap?,
    onChange: (StudioDesign) -> Unit, onClose: () -> Unit, entry: StudioCanvaEntry = StudioCanvaEntry.Design,
    connectionOnly: Boolean = false,
    guideAttemptId: String? = null
) {
    val guide = LocalGuideRuntime.current
    fun guideTicket(step: String) = guide?.ticket()?.takeIf { guide.ownsAttempt(StudioGuide.ID, guideAttemptId) && it.stepId == step }
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var activeProfile by remember { mutableStateOf<StudioCanvaConnection.Settings?>(null) }
    var endpoint by remember{mutableStateOf("")}
    var session by remember{mutableStateOf("")}
    var ticket by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf("")}
    var replace by rememberSaveable{mutableStateOf(false)}
    var confirmUnlink by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(entry == StudioCanvaEntry.Settings) }
    var profile by remember { mutableStateOf("") }
    var connected by remember { mutableStateOf<Boolean?>(null) }
    var statusChecking by remember { mutableStateOf(false) }
    var templatesAvailable by remember { mutableStateOf<Boolean?>(null) }
    var manageAccount by remember { mutableStateOf(false) }
    var attempt by rememberSaveable { mutableStateOf<String?>(null) }
    var manualConnection by rememberSaveable { mutableStateOf(false) }
    var showTemplates by remember { mutableStateOf(false) }
    var templateQuery by remember { mutableStateOf("") }
    var searchedQuery by remember { mutableStateOf("") }
    var templatePage by remember { mutableStateOf<CanvaGateway.TemplatePage?>(null) }
    var selectedTemplate by remember { mutableStateOf<Pair<CanvaGateway.Template, Boolean>?>(null) }
    var autofillJobId by remember(design.id, back, design.dimensions) { mutableStateOf<String?>(null) }
    var autofillReady by remember(design.id, back, design.dimensions) { mutableStateOf(false) }
    var autofilling by remember { mutableStateOf(false) }
    val linkedDesign = design.canvaId(back)
    var exportJobId by rememberSaveable(design.id, back, linkedDesign) { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var exporting by remember { mutableStateOf(false) }
    var manual by remember{mutableStateOf(false)}
    var entryHandled by rememberSaveable { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var exportReady by remember(activeProfile, linkedDesign) { mutableStateOf(false) }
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
        }catch(e:CancellationException){throw e}catch(e:Exception){message="Saved connection unavailable. Enter credentials again."}finally{loaded=true}
    }
    LaunchedEffect(activeProfile, design.id, design.dimensions, back) {
        val saved = activeProfile
        autofillReady = false
        autofillJobId = null
        if (saved != null) {
            try {
                autofillJobId = withContext(Dispatchers.IO) {
                    connection.autofillCheckpoint(saved, design, back).load()
                }
                autofillReady = true
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { message = "Could not read the saved Canva template job." }
        }
    }
    LaunchedEffect(activeProfile, linkedDesign) {
        val saved = activeProfile
        if (saved != null) {
            statusChecking = true
            try {
                val status = CanvaGateway(saved.endpoint, { saved.session }).connectionStatus()
                connected = status?.connected
                templatesAvailable = status?.templates
                if (linkedDesign != null && exportJobId == null) {
                    exportJobId = withContext(Dispatchers.IO) {
                        connection.exportCheckpoint(saved, linkedDesign).load()
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: CanvaGatewayError) {
                if (error.code == 401) {
                    connected = false
                    message = if (saved.publicAccount) "Canva session expired. Reconnect to continue."
                        else "Gateway session expired. Import a new connection profile."
                }
            }
            catch (_: Exception) { message = "Gateway status unavailable. Check the connection and try again." }
            finally { exportReady = true; statusChecking = false }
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
    suspend fun saveAutofill(id: String?) {
        val saved = requireNotNull(activeProfile)
        withContext(Dispatchers.IO) {
            val checkpoint = connection.autofillCheckpoint(saved, design, back)
            if (id == null) checkpoint.clear() else checkpoint.save(id)
        }
        autofillJobId = id
    }
    fun open(url:String){
        val parsed=url.toHttpUrl()
        require(parsed.isHttps && parsed.host=="www.canva.com" && parsed.port == 443 && parsed.username.isEmpty() && parsed.password.isEmpty())
        context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(parsed.toString())))
    }
    fun run(action:suspend (CanvaGateway)->Unit){
        if(busy)return
        val saved = activeProfile ?: return
        busy=true;message=""
        running = scope.launch{
            try{action(CanvaGateway(saved.endpoint,{saved.session}))}
            catch(e:CancellationException){throw e}
            catch (error: CanvaExportFailed) {
                runCatching { saveCheckpoint(null) }.onFailure { if (it is CancellationException) throw it }
                message = when (error.reason) {
                    "single_page_required" -> "Keep one page in Canva, then retrieve the artwork again."
                    "size_mismatch" -> {
                        val pixels = CanvaGeometry.pixels(design.dimensions)
                        "The PNG size does not match this card. Use ${pixels.width} × ${pixels.height} px in Canva, then try again."
                    }
                    else -> "Canva could not export this design. You can start a new export."
                }
            }
            catch(error: CanvaAutofillFailed) {
                runCatching { saveAutofill(null) }.onFailure { if (it is CancellationException) throw it }
                message = when (error.reason) {
                    "incompatible_template_pages" -> "Choose a single-page template sized to this card."
                    "incompatible_template" -> "The template fields changed. Choose a compatible template."
                    "cover_upload_failed" -> "Canva could not upload the cover. Try another template or import a PNG."
                    else -> "Canva could not fill this template. Try another template or import a PNG."
                }
            }
            catch(error:CanvaGatewayError){message=when(error.code) {
                401 -> {
                    connected = false
                    if (saved.publicAccount) "Canva session expired. Reconnect to continue."
                    else "Gateway session expired. Import a new connection profile."
                }
                403 -> if (error.reason in setOf("templates_disabled", "templates_unavailable")) {
                    templatesAvailable = false
                    "Brand Templates are unavailable. You can create a sized design or import a PNG."
                } else "Canva denied access. Check your account permissions or import a PNG."
                404 -> "Canva could not find this item. Check your gateway, or start a new job."
                409 -> { connected = false; "Connect Canva again, or import a finished PNG." }
                422 -> "Choose a template with a playlist_title text field and an optional playlist_cover image field."
                429 -> "Canva is receiving too many requests. Try again shortly."
                else -> "The Canva gateway could not complete this operation."
            }}
            catch(e:Exception){message="Canva operation failed. Check connection settings and try again."}
            finally{busy=false;exporting=false;autofilling=false}
        }
    }
    suspend fun openEditor(gateway: CanvaGateway, linked: StudioDesign) {
        val tutorialTicket = guideTicket("canva")
        val settings = requireNotNull(activeProfile)
        val id = requireNotNull(linked.canvaId(back))
        val attempt = canvaNonce()
        withContext(Dispatchers.IO) { connection.returnCheckpoint.clear() }
        val launch = try { gateway.beginReturn(id, linked.id, back, attempt) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
        if (launch != null) {
            val checkpoint = StudioCanvaReturn(
                launch.id, attempt, linked.id, back, id, connection.fingerprint(settings), launch.expires
            )
            withContext(Dispatchers.IO) { connection.returnCheckpoint.save(checkpoint.encode()) }
            open(launch.editUrl)
            tutorialTicket?.let { guide?.accept(it, "studio.canva.opened") }
            return
        }
        // Older and offline gateways still support manual Update artwork.
        val url = try { gateway.editor(id) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { linked.canvaUrl(back) ?: throw failure }
        open(url)
        tutorialTicket?.let { guide?.accept(it, "studio.canva.opened") }
    }
    fun editInCanva() {
        val cached = design.canvaUrl(back)
        if (activeProfile != null && connected != false) run { gateway ->
            openEditor(gateway, design)
            onClose()
        } else if (cached != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { connection.returnCheckpoint.clear() }
                    val tutorialTicket = guideTicket("canva")
                    open(cached)
                    tutorialTicket?.let { guide?.accept(it, "studio.canva.opened") }
                    onClose()
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { message = "Cannot open Canva editor." }
            }
        } else message = "Connect Canva to open this design."
    }
    LaunchedEffect(loaded, exportReady, connected) {
        if (!loaded || entryHandled || linkedDesign == null) return@LaunchedEffect
        if (entry == StudioCanvaEntry.Edit) {
            entryHandled = true
            editInCanva()
        } else if (entry == StudioCanvaEntry.Update && exportReady && activeProfile != null && connected != false) {
            entryHandled = true
            replace = true
        }
    }
    suspend fun linkAndOpen(gateway: CanvaGateway, created: CanvaGateway.Design) {
        val linked = design.linkCanva(back, created.id, created.editUrl)
        store.save(linked)
        onChange(linked)
        openEditor(gateway, linked)
        onClose()
    }

    suspend fun finishAutofill(gateway: CanvaGateway, id: String) {
        autofilling = true
        message = "Waiting for Canva to fill the template…"
        val created = gateway.awaitAutofill(id)
        if (created == null) {
            message = "Canva is still processing. Resume the template job to check again."
            return
        }
        val linked = design.linkCanva(back, created.id, created.editUrl)
        store.save(linked)
        onChange(linked)
        saveAutofill(null)
        openEditor(gateway, linked)
        onClose()
    }
    fun useProfile(settings: StudioCanvaConnection.Settings, authorized: Boolean) {
        attempt = null
        exportJobId = null
        connected = if (authorized) true else null
        templatesAvailable = null
        manualConnection = false
        showTemplates = false
        templatePage = null
        selectedTemplate = null
        activeProfile = settings
        endpoint = ""
        session = ""
        profile = ""
        advanced = false
        message = if (authorized) "Canva connected." else "Profile saved. Connect Canva to authorize this gateway."
    }

    fun saveProfile(settings: StudioCanvaConnection.Settings) {
        busy=true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    connection.enrollmentCheckpoint.clear()
                    connection.returnCheckpoint.clear()
                    connection.save(settings)
                }
                useProfile(settings, authorized = false)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { message="Could not save the connection profile." }
            finally { busy=false }
        }
    }
    AlertDialog(onDismissRequest={if(!busy)onClose()},title={Text(if(connectionOnly) "Canva connection" else if(back)"Canva · rear cover" else "Canva · front cover")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            val pixels=CanvaGeometry.pixels(design.dimensions)
            val ready = !busy && activeProfile != null
            var more by rememberSaveable { mutableStateOf(entry == StudioCanvaEntry.Settings) }
            Text(when {
                !loaded || statusChecking -> "Checking Canva connection…"
                activeProfile == null -> "Canva not configured"
                connected == true -> "Canva connected"
                connected == false -> "Canva needs reconnection"
                else -> "Canva connection status unavailable"
            }, style = MaterialTheme.typography.bodySmall)
            if (!connectionOnly) {
            if(linkedDesign==null){
                Button(modifier=Modifier.fillMaxWidth(),enabled=ready && connected != false,onClick={run{
                    val created=it.create(design.title+if(back)" · rear" else " · front",design.dimensions)
                    linkAndOpen(it, created)
                }}){Text("Create in Canva")}
            }else{
                Button(modifier=Modifier.fillMaxWidth(), enabled = !busy, onClick = ::editInCanva) { Text("Edit in Canva") }
                OutlinedButton(modifier=Modifier.fillMaxWidth(),enabled=ready && exportReady && connected != false,onClick={replace=true}){Text(if(exportJobId == null) "Refresh artwork" else "Resume export")}
            }
            }
            if (loaded && (activeProfile == null || (activeProfile?.publicAccount == true && connected == false))) {
                StudioCanvaEnrollment(connection, reauthorize = activeProfile != null) {
                    useProfile(it, authorized = true)
                }
            }
            if (ready && activeProfile?.publicAccount != true && (connected == false || more || attempt != null || manualConnection)) {
                OutlinedButton(enabled=attempt==null,onClick={run{
                    val request = canvaNonce()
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
            OutlinedButton(modifier=Modifier.fillMaxWidth(), enabled=!busy, onClick={more=!more}) {
                Text(if(more) "Fewer options" else "More options")
            }
            if (loaded && !statusChecking && activeProfile != null && connected == null && !more) {
                TextButton(enabled = !busy, onClick = { more = true }) { Text("Connection help") }
            }
            if(more) {
            if (activeProfile?.publicAccount == true && connected != false) {
                TextButton(enabled = !busy, onClick = { manageAccount = true }) { Text("Manage Canva devices") }
            }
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
                if (activeProfile?.publicAccount != true) TextButton(enabled=!busy,onClick={
                    scope.launch{
                        try{kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){connection.clear();connection.returnCheckpoint.clear();connection.enrollmentCheckpoint.clear()};activeProfile=null;showTemplates=false;templatePage=null;selectedTemplate=null;endpoint="";session="";ticket="";attempt=null;manualConnection=false;connected=null;exportJobId=null;message="Local connection removed"}
                        catch(e:CancellationException){throw e}catch(e:Exception){message="Could not remove saved connection"}
                    }
                }){Text("Forget")}
            }
            }
            if (!connectionOnly) {
            if(linkedDesign == null) {
                if (autofillJobId != null) {
                    OutlinedButton(enabled = ready && connected != false, onClick = {
                        run { finishAutofill(it, requireNotNull(autofillJobId)) }
                    }) { Text("Resume template job") }
                    TextButton(enabled = ready, onClick = {
                        run { saveAutofill(null); message = "Saved template job cleared." }
                    }) { Text("Clear saved template job") }
                } else if (autofillReady && connected != false && templatesAvailable != false) {
                    OutlinedButton(enabled = ready, onClick = {
                        if (showTemplates) showTemplates = false
                        else run {
                            templatePage = it.templates("")
                            templateQuery = ""
                            searchedQuery = ""
                            showTemplates = true
                        }
                    }) { Text(if (showTemplates) "Hide Brand Templates" else "Browse Brand Templates") }
                    if (showTemplates) {
                        OutlinedTextField(templateQuery, { templateQuery = it.take(200) },
                            label = { Text("Search Brand Templates") }, singleLine = true, enabled = !busy)
                        TextButton(enabled = ready, onClick = {
                            val query = templateQuery.trim()
                            run { templatePage = it.templates(query); searchedQuery = query }
                        }) { Text("Search") }
                        val page = templatePage
                        if (page?.items?.isEmpty() == true) Text("No Brand Templates found.")
                        page?.items?.forEach { template ->
                            TextButton(enabled = ready, onClick = {
                                run { gateway ->
                                    selectedTemplate = template to gateway.templateAcceptsCover(template.id)
                                }
                            }) {
                                Text(template.title)
                            }
                        }
                        page?.continuation?.let { cursor ->
                            TextButton(enabled = ready, onClick = {
                                run { templatePage = it.templates(searchedQuery, cursor) }
                            }) { Text("Next page") }
                        }
                    }
                }
                if (templatesAvailable == false) Text("Use a sized design or import a PNG with this Canva connection.")
            } else {
                if (exportJobId != null) TextButton(enabled=ready,onClick={run{saveCheckpoint(null);message="Ready to start a fresh export."}}){Text("Discard export checkpoint")}
                TextButton(enabled = !busy, onClick = { confirmUnlink = true }) { Text("Unlink Canva design") }
            }
            Text("Manual Canva workflow")
            Text("Create a custom design: ${pixels.width} × ${pixels.height} px. Export one page as PNG, including the cutting allowance.")
            OutlinedButton(enabled=!busy,onClick={
                try{open("https://www.canva.com/")}catch(e:Exception){message="Cannot open Canva"}
            }){Text("Open Canva")}
            OutlinedButton(enabled=!busy,onClick={manual=true}){Text("Import finished PNG")}
            HorizontalDivider()
            }
            }
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(autofilling)TextButton(onClick={running?.cancel();message="Template job paused."}){Text("Pause template job")}
            if(exporting)TextButton(onClick={running?.cancel();message="Export paused. Resume to continue checking it."}){Text("Pause export")}
            if(message.isNotEmpty())Text(message)
        }
    },confirmButton={TextButton(enabled=!busy,onClick=onClose){Text("Done")}})
    val account = activeProfile
    if (manageAccount && account?.publicAccount == true) StudioCanvaDevices(
        gateway = remember(account) { CanvaGateway(account.endpoint, { account.session }) },
        onClose = { manageAccount = false },
        onDisconnected = { result ->
            manageAccount = false
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        connection.clear()
                        connection.enrollmentCheckpoint.clear()
                        connection.returnCheckpoint.clear()
                    }
                    activeProfile = null
                    connected = null
                    message = result
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { message = "Session ended. CardLAB could not clear it from this device." }
                finally { busy = false }
            }
        }
    )
    selectedTemplate?.let { (template, acceptsCover) ->
        val coverRef = if (acceptsCover) {
            playlist?.artwork ?: design.playlistArtwork ?:
                design.layers.firstOrNull {
                    design.playlistId != null && it.imageRef?.startsWith("https://") == true
                }?.imageRef
        } else null
        fun createTemplate(includeCover: Boolean) {
            selectedTemplate = null
            run { gateway ->
                val cover = if (includeCover && coverRef != null) {
                    val bitmap = loadCover(coverRef)
                    if (bitmap == null) {
                        selectedTemplate = template to acceptsCover
                        message = "Could not load the playlist cover. You can create with the title only."
                        return@run
                    }
                    withContext(Dispatchers.Default) {
                        val output = java.io.ByteArrayOutputStream()
                        check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, output))
                        android.util.Base64.encodeToString(output.toByteArray(), android.util.Base64.NO_WRAP)
                    }
                } else null
                val job = gateway.startAutofill(
                    template.id, design.title + if (back) " · rear" else " · front",
                    playlist?.title ?: design.playlistTitle ?: design.title, design.dimensions, cover
                )
                saveAutofill(job)
                finishAutofill(gateway, job)
            }
        }
        AlertDialog(
            onDismissRequest = { selectedTemplate = null },
            title = { Text(template.title) },
            text = {
                Column {
                    Text(if (coverRef != null) "Send the playlist title and cover to the connected Canva account."
                        else "Send the title to the connected Canva account. You can add artwork in Canva.")
                    if (message.isNotEmpty()) Text(message)
                }
            },
            confirmButton = {
                TextButton(onClick = { createTemplate(coverRef != null) }) {
                    Text(if (coverRef != null) "Use title and cover" else "Create and open")
                }
            },
            dismissButton = {
                Row {
                    if (coverRef != null) TextButton(onClick = { createTemplate(false) }) { Text("Title only") }
                    TextButton(onClick = { selectedTemplate = null }) { Text("Cancel") }
                }
            }
        )
    }
    if (confirmUnlink) AlertDialog(
        onDismissRequest = { confirmUnlink = false },
        title = { Text(if (back) "Unlink the rear Canva design?" else "Unlink the front Canva design?") },
        text = { Text("The Canva design and local artwork will still be available. You can link a new template to this side.") },
        confirmButton = {
            TextButton(onClick = {
                confirmUnlink = false
                busy = true
                scope.launch {
                    try {
                        val unlinked = design.linkCanva(back, null, null)
                        store.save(unlinked)
                        onChange(unlinked)
                        message = "Canva design unlinked."
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { message = "Could not save the Canva link change." }
                    finally { busy = false }
                }
            }) { Text("Unlink") }
        },
        dismissButton = { TextButton(onClick = { confirmUnlink = false }) { Text("Cancel") } }
    )
    if(manual)AlertDialog(onDismissRequest={manual=false},title={Text("Replace selected cover?")},text={Text("Choose a PNG exported from Canva. Undo restores the previous layers.")},
        confirmButton={TextButton(onClick={manual=false;manualPicker.launch("image/png")}){Text("Choose PNG")}},dismissButton={TextButton(onClick={manual=false}){Text("Cancel")}})
    if(replace)AlertDialog(onDismissRequest={replace=false},title={Text(if(back)"Update rear artwork?" else "Update front artwork?")},text={Text("Import the latest saved Canva artwork for this face. Undo restores the previous layers.")},
        confirmButton={TextButton(onClick={replace=false;run{
            val tutorialTicket = guideTicket("refresh")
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
            tutorialTicket?.let { guide?.accept(it, "studio.artwork.ready") }
        }}){Text("Import")}},dismissButton={TextButton(onClick={
            replace=false
            if (entry == StudioCanvaEntry.Update) onClose()
        }){Text("Cancel")}})
}
