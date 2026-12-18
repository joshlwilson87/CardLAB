package com.cardlab.android

import com.cardlab.android.tutorial.*
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.request.ImageRequest
import coil.request.SuccessResult
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner

@Composable
internal fun StudioHost(
    session: StudioSession,
    playlists: List<Playlist>,
    returnAfterEditor: Boolean,
    onClose: () -> Unit,
    hubHeader: @Composable () -> Unit,
    hubNavigation: @Composable () -> Unit,
    guideAttemptId: String? = null,
    loadTrackTitles: suspend (String) -> List<StudioTrackMetadata> = { emptyList() }
) {
    val context=LocalContext.current
    val store=remember{StudioStore(context)}
    val scope=rememberCoroutineScope()
    var projects by remember{mutableStateOf(emptyList<StudioDesign>())}
    var editor by session::editor
    val guide = LocalGuideRuntime.current
    val guideProgress = guide?.progress
    fun studioTicket(step: String): GuideRuntime.Ticket? =
        guide?.ticket()?.takeIf {
            (guide.ownsAttempt(StudioGuide.ID, guideAttemptId) || guide.ownsAttempt("studio-print", guideAttemptId)) && it.stepId == step
        }
    LaunchedEffect(editor?.design?.id, editor?.back, guideProgress) {
        if (editor != null) {
            studioTicket("select")?.let { guide?.accept(it, "studio.editor.ready") }
            if (editor?.back == true) studioTicket("rear")?.let { guide?.accept(it, "studio.rear.selected") }
        }
    }
    var projectId by rememberSaveable { mutableStateOf(editor?.design?.id) }
    var rearSide by rememberSaveable { mutableStateOf(editor?.back ?: false) }
    var queue by remember{mutableStateOf(emptyList<StudioPrintItem>())}
    var cleaning by remember{mutableStateOf(false)}
    var confirmCleanup by remember{mutableStateOf(false)}
    var closing by remember{mutableStateOf(false)}
    var importTarget by remember{mutableStateOf<Pair<StudioEditorState,Boolean>?>(null)}
    var queueReady by remember{mutableStateOf(false)}
    var printing by rememberSaveable{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var pendingResize by remember{mutableStateOf<CardDimensions?>(null)}
    var dimensions by remember{mutableStateOf(false)}
    var notice by remember{mutableStateOf("")}
    var rename by remember{mutableStateOf(false)}
    var canva by rememberSaveable { mutableStateOf<StudioCanvaEntry?>(null) }
    var snap by rememberSaveable { mutableStateOf(true) }
    var editorSettings by rememberSaveable { mutableStateOf(false) }
    var templates by rememberSaveable { mutableStateOf(false) }
    var newTemplate by rememberSaveable { mutableStateOf(false) }
    val connection = remember { StudioCanvaConnection(context) }
    var resumeCount by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val lifecycle = (context as? LifecycleOwner)?.lifecycle
        val listener = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeCount++
        }
        lifecycle?.addObserver(listener)
        onDispose { lifecycle?.removeObserver(listener) }
    }
    LaunchedEffect(queueReady, resumeCount, session.canvaReturnRequested, editor?.design?.id, editor?.back,
        editor?.design?.canvaId(editor?.back == true), canva, printing) {
        if (!queueReady || canva != null || printing) return@LaunchedEffect
        val requested = session.canvaReturnRequested
        try {
            val saved = withContext(Dispatchers.IO) {
                val profile = connection.load() ?: return@withContext null
                val pending = connection.returnCheckpoint.load()?.let(StudioCanvaReturn::decode)
                    ?: return@withContext null
                if (!pending.isCurrent(connection.fingerprint(profile), System.currentTimeMillis())) {
                    connection.returnCheckpoint.clear()
                    return@withContext null
                }
                profile to pending
            } ?: return@LaunchedEffect
            val (profile, pending) = saved
            var state = editor
            if (state == null && requested) {
                val project = projects.firstOrNull { pending.matches(it, pending.back) } ?: return@LaunchedEffect
                state = StudioEditorState(project).apply { side(pending.back) }
                editor = state
                return@LaunchedEffect // Re-run with the restored project/face.
            }
            if (state == null) return@LaunchedEffect
            if (!pending.matches(state.design, state.back)) {
                if (requested) notice = "Open the Canva project and face to review its artwork."
                return@LaunchedEffect
            }
            val status = CanvaGateway(profile.endpoint, { profile.session }).returnStatus(pending.id, pending.attempt)
            if (pending.accepts(status) && editor === state && pending.matches(state.design, state.back)) {
                val claimed = withContext(Dispatchers.IO) {
                    if (connection.returnCheckpoint.load() != pending.encode()) false
                    else { connection.returnCheckpoint.clear(); true }
                }
                if (claimed && editor === state && pending.matches(state.design, state.back)) {
                    canva = StudioCanvaEntry.Update
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            if (requested) notice = "Canva return is unavailable. You can use Update artwork."
        } finally {
            if (requested) session.canvaReturnRequested = false
        }
    }
    val images=remember{mutableStateMapOf<String,Bitmap>()}
    fun task(action:suspend ()->Unit){scope.launch{
        try{error="";action()}catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"Studio operation failed"}
    }}
    fun refs(design:StudioDesign,back:Boolean)=
        (if(back)design.backLayers.orEmpty() else design.layers).mapNotNull{it.imageRef}.distinct()
    suspend fun artwork(ref:String,edge:Int):Bitmap? =
        if(ref.startsWith("local:"))store.loadLocal(ref,edge) else if(ref.startsWith("https://")){
            store.loadArtwork(ref,edge) ?: run {
                val result=coil.Coil.imageLoader(context).execute(ImageRequest.Builder(context).data(ref).allowHardware(false).size(1600).build())
                (result as? SuccessResult)?.drawable?.toBitmap()?.also{store.saveArtwork(ref,it)}
                store.loadArtwork(ref,edge)
            }
        }else null
    val visibleRefs=if(printing)queue.flatMap{refs(it.design,it.back)}.distinct()
        else editor?.let{refs(it.design,it.back)} ?: projects.flatMap{refs(it,false)}.distinct()
    LaunchedEffect(visibleRefs,printing,editor==null){
        images.clear()

        try{
            val edge=minOf(if(printing || editor==null)256 else 1024,kotlin.math.sqrt(8_000_000.0/visibleRefs.size.coerceAtLeast(1)).toInt().coerceAtLeast(1))
            for(ref in visibleRefs){
                if(images.containsKey(ref))continue
                val bitmap=artwork(ref,edge) ?: continue
                images[ref]=bitmap
            }
        }catch(e:CancellationException){throw e}catch(e:Exception){error="Some preview artwork could not be loaded"}
    }
    LaunchedEffect(Unit){try{
        projects=store.list()
        if (editor == null) {
            editor = projects.firstOrNull { it.id == projectId }?.let { StudioEditorState(it).apply { if (rearSide && it.backLayers != null) side(true) } }

        }
        queue=store.loadQueue();store.recoveryNotice?.let{notice=it};queueReady=true}catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"Cannot load projects or print queue"}}
    LaunchedEffect(queue,queueReady){if(queueReady){try{store.saveQueue(queue)}catch(e:CancellationException){throw e}catch(e:Exception){error="Print queue could not be saved"}}}
    LaunchedEffect(editor?.design){
        val draft=editor?.design ?: return@LaunchedEffect
        projectId = draft.id
        kotlinx.coroutines.delay(300)
        try { store.save(draft); projects=store.list() }
        catch(e:CancellationException){throw e}
        catch(e:Exception){error="Automatic save failed: "+(e.message?:"storage error")}
    }
    LaunchedEffect(editor?.back) { editor?.let { rearSide = it.back } }
    fun closeEditor(){
        val target=editor ?: return
        if(closing)return
        closing=true
        task{try{store.save(target.design);projects=store.list();if(editor===target){editor=null;projectId=null;if(returnAfterEditor)onClose()};notice="Design saved"}finally{closing=false}}
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->
        val target=importTarget;importTarget=null
        if(uri!=null && target!=null)task{
            val ref=store.importImage(uri)
            val bitmap=requireNotNull(store.loadLocal(ref,1024)){"Cannot read imported artwork"}
            val aspect=try{bitmap.width.toDouble()/bitmap.height}finally{bitmap.recycle()}
            if(editor===target.first && target.first.back==target.second)
                target.first.add(StudioLayerKind.IMAGE,ref,aspect)
            else notice="Image import cancelled: project changed"
        }
    }
    fun back(){when{cleaning||busy->Unit;printing->printing=false;editor!=null->closeEditor();else->onClose()}}
    BackHandler{back()}
    var downloadSnapshot by remember { mutableStateOf<List<StudioPrintItem>?>(null) }
    fun exportPdf(destination:android.net.Uri?,snapshot:List<StudioPrintItem> = queue.toList()){
        if(busy)return
        busy=true
        val exportTicket = studioTicket("export")
        task{try{
            val printImages=mutableMapOf<String,Bitmap>()
            val keys=snapshot.flatMap{refs(it.design,it.back)}.distinct()
            val edge=minOf(3200,kotlin.math.sqrt(16_000_000.0/keys.size.coerceAtLeast(1)).toInt())
            for(ref in keys)printImages[ref]=artwork(ref,edge)
                ?: kotlin.error("Some artwork is unavailable. Reconnect or replace the image.")
            if(destination==null)context.startActivity(StudioPrint.shareIntent(context,snapshot,printImages))
            else {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
                    requireNotNull(context.contentResolver.openOutputStream(destination,"wt")).use{
                        StudioPrint.export(snapshot,printImages,it)
                    }
                }
                notice="PDF saved"
            }
            exportTicket?.let { guide?.accept(it, "studio.pdf.ready") }
        }finally{busy=false}}
    }
    val downloadPicker=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")){uri->
        val snapshot=downloadSnapshot
        downloadSnapshot=null
        if(uri!=null && snapshot!=null)exportPdf(uri,snapshot)
        else if(uri!=null)error="Download interrupted. Please try again."
    }
    LaunchedEffect(notice){
        if(notice.isNotEmpty()){
            android.widget.Toast.makeText(context,notice,android.widget.Toast.LENGTH_SHORT).show()
            notice=""
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(top = if (editor == null) CardLabPageTopPadding else 4.dp)){
        if(error.isNotEmpty())Text(error,color=MaterialTheme.colorScheme.error,modifier=Modifier.padding(12.dp))
        if(!queueReady){ Box(Modifier.padding(horizontal = 16.dp)) { hubHeader() }; if(error.isEmpty())LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else if(printing) Box(Modifier.fillMaxSize()) { StudioQueueScreen(queue,{queue=it},{
            exportPdf(null)
        },{printing=false},busy,images,onDownload={
            if(!busy){downloadSnapshot=queue.toList();downloadPicker.launch("CardLAB-print.pdf")}
        }) }
        else if(cleaning){LinearProgressIndicator(Modifier.fillMaxWidth())}
        else if(closing){LinearProgressIndicator(Modifier.fillMaxWidth())}
        else if(editor!=null){
            val state=editor!!
            var options by remember { mutableStateOf(false) }
            var tracklist by rememberSaveable(state.design.id) { mutableStateOf(false) }
            if (tracklist && state.back) {
                key(state.design.id) {
                    StudioTracklistDialog(state.design,
                        loadTitles = { state.design.playlistId?.let { loadTrackTitles(it) }.orEmpty() },
                        onApply = { layers ->
                            if (editor === state) {
                                state.replaceRearTracklist(layers)
                                studioTicket("tracklist")?.let { guide?.accept(it, "studio.tracklist.ready") }
                            }
                            tracklist = false
                        }, onClose = { tracklist = false })
                }
            }
            var queueOptions by remember { mutableStateOf(false) }
            fun addToQueue() {
                if (queue.sumOf { it.copies } < 200) {
                    queue = queue + StudioPrintItem(state.design, state.back)
                    printing = true
                    studioTicket("queue")?.let { guide?.accept(it, "studio.queued") }
                } else notice = "The print queue is full."
            }
            canva?.let { entry ->
                key(state.design.id, state.back, entry) {
                    StudioCanvaDialog(
                        state.design, state.back, store,
                        playlist = playlists.firstOrNull { it.id == state.design.playlistId },
                        loadCover = { artwork(it, 512) },
                        onChange = { state.change(it) },
                        onClose = { canva = null },
                        entry = entry, guideAttemptId = guideAttemptId
                    )
                }
            }
            StudioEditorScreen(
                state, images,
                onImport = { importTarget = state to state.back; picker.launch("image/*") },
                onSave = { design -> val ticket = studioTicket("save"); task { store.save(design); projects = store.list(); notice = "Design saved"; ticket?.let { guide?.accept(it, "studio.saved") } } },
                onClose = ::closeEditor,
                snap = snap,
                workspaceActions = {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box {
                            StudioAction("More options", Icons.Outlined.Edit, onClick = { options = true })
                            DropdownMenu(expanded = options, onDismissRequest = { options = false }) {
                                DropdownMenuItem(text = { Text("Rename") }, onClick = { options = false; rename = true })
                                DropdownMenuItem(text = { Text("Label dimensions") }, onClick = { options = false; dimensions = true })
                                DropdownMenuItem(text = { Text("Replace front with template") }, onClick = { options = false; templates = true })
                                DropdownMenuItem(text = { Text("Studio settings") }, onClick = { options = false; editorSettings = true })
                            }
                        }
                        Box(Modifier.guideTarget(StudioGuide.QUEUE)) {
                            StudioAction("Print queue", Icons.AutoMirrored.Outlined.List, onClick = { queueOptions = true })
                            DropdownMenu(expanded = queueOptions, onDismissRequest = { queueOptions = false }) {
                                DropdownMenuItem(text = { Text("Add this face to queue") }, onClick = { queueOptions = false; addToQueue() })
                                DropdownMenuItem(text = { Text("View print queue") }, onClick = { queueOptions = false; printing = true })
                            }
                        }
                        
                    }
                },
                onDesignInCanva = { canva = StudioCanvaEntry.Design },
                onEditInCanva = { canva = StudioCanvaEntry.Edit },
                onUpdateArtwork = { canva = StudioCanvaEntry.Update },
                onGenerateTracklist = { tracklist = true }
            )
            if (editorSettings) AlertDialog(
                onDismissRequest = { editorSettings = false },
                title = { Text("Studio settings") },
                text = {
                    Column {
                        FilterChip(selected = snap, onClick = { snap = !snap }, label = { Text("Snap to edges and centre") })
                        TextButton(onClick = { editorSettings = false; canva = StudioCanvaEntry.Settings }) {
                            Text("Canva connection and import")
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { editorSettings = false }) { Text("Done") } }
            )
            if(templates)AlertDialog(onDismissRequest={templates=false},title={Text("Replace front design with template?")},text={
                Column {
                    Text("Your current front layers will be replaced. Undo restores them.")
                    StudioTemplates.names.forEachIndexed{index,name->
                        TextButton(onClick={
                            val current=state.design
                            val artwork=current.layers.firstOrNull{it.kind==StudioLayerKind.IMAGE}?.imageRef
                            val next=StudioTemplates.create(current.title,artwork,current.playlistId,index)
                            state.change(current.copy(layers=next.layers,rearStyle=current.rearStyle ?: if(current.backLayers!=null)current.style(true) else null,background=next.background,gradientEnd=next.gradientEnd,gradientAngle=next.gradientAngle))
                            templates=false
                        }){Text(name)}
                    }
                }
            },confirmButton={TextButton(onClick={templates=false}){Text("Cancel")}})
            if(rename){
                var title by remember(state.design.id){mutableStateOf(state.design.title)}
                AlertDialog(onDismissRequest={rename=false},title={Text("Design name")},text={OutlinedTextField(title,{title=it},singleLine=true)},confirmButton={TextButton(enabled=title.isNotBlank(),onClick={state.change(state.design.copy(title=title.trim()));rename=false}){Text("Apply")}},dismissButton={TextButton(onClick={rename=false}){Text("Cancel")}})
            }
            if(dimensions)StudioDimensionsDialog(state.design.dimensions,{dimensions=false}){d->dimensions=false;if((state.design.canvaDesignId!=null || state.design.rearCanvaId!=null) && CanvaGeometry.pixels(d)!=CanvaGeometry.pixels(state.design.dimensions))pendingResize=d else state.change(state.design.resize(d))}
            pendingResize?.let{d->AlertDialog(onDismissRequest={pendingResize=null},title={Text("Change Canva design size?")},text={Text("Existing Canva links will be detached. Your Canva designs and local artwork are preserved. Create new sized designs after resizing. Undo restores the links.")},confirmButton={TextButton(onClick={state.change(state.design.resize(d));pendingResize=null}){Text("Resize")}},dismissButton={TextButton(onClick={pendingResize=null}){Text("Cancel")}})}
        }else {
            if(confirmCleanup)AlertDialog(
                onDismissRequest={confirmCleanup=false},
                title={Text("Clean unused artwork?")},
                text={Text("Remove artwork older than seven days that is not used by saved designs or the print queue.")},
                confirmButton={
                    TextButton(onClick={
                        confirmCleanup=false
                        cleaning=true
                        task{
                            try{
                                store.saveQueue(queue)
                                val count=store.cleanUnusedArtwork()
                                notice="Removed $count unused artwork files"
                            }finally{cleaning=false}
                        }
                    }){Text("Clean")}
                },
                dismissButton={TextButton(onClick={confirmCleanup=false}){Text("Cancel")}}
            )
            Box(Modifier.padding(horizontal = 16.dp)) { hubHeader() }
            StudioProjectLibrary(
                projects, { editor = StudioEditorState(StudioTemplates.create("New card", null)) },
                { editor = StudioEditorState(it) }, { p -> task { store.save(p.duplicate()); projects = store.list() } },
                { p -> task { store.delete(p.id); projects = store.list() } },
                { printing = true }, { newTemplate = true }, { confirmCleanup = true },
                images, { p, title -> task { store.rename(p.id, title); projects = store.list(); notice = "Design renamed" } },
                Modifier.weight(1f), queue.sumOf { it.copies }
            )
            hubNavigation()
            if (newTemplate) AlertDialog(
                onDismissRequest = { newTemplate = false },
                title = { Text("Choose a label template") },
                text = {
                    Column {
                        StudioTemplates.names.forEachIndexed { index, name ->
                            TextButton(onClick = {
                                newTemplate = false
                                editor = StudioEditorState(StudioTemplates.create("New card", null, style = index))
                            }) { Text(name) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { newTemplate = false }) { Text("Cancel") } }
            )
        }
    }
}
