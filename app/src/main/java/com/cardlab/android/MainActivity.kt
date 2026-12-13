package com.cardlab.android
import android.os.Bundle
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.content.Intent
import android.provider.Settings
import com.cardlab.android.nfc.CardEngine
import com.cardlab.android.nfc.CardMaintenance
import com.cardlab.android.nfc.Payload
import java.util.concurrent.atomic.AtomicInteger
import androidx.activity.viewModels
import androidx.activity.compose.BackHandler
import androidx.core.content.ContextCompat
import androidx.compose.runtime.saveable.rememberSaveable
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.cardlab.android.nfc.CardWrite
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.async

class MainActivity : ComponentActivity() {
 private var page by mutableStateOf("Home")
 private var appearance by mutableStateOf(CardLabAppearance.System)
 private var settingsReturnPage by mutableStateOf("Home")
 private val studioSession by viewModels<StudioSession>()
 private val playlistIntegration by viewModels<PlaylistIntegrationModel>()
 private var studioSeedId by mutableStateOf<String?>(null)
 private var studioReturnPage by mutableStateOf("Home")
 private var detailFromCreation by mutableStateOf(false)
 private var selected by mutableStateOf<Playlist?>(null)
 private val scan by viewModels<NfcSession>()
 private val app get() = application as CardLabApp
 private val scanning get() = app.scanning
 private val client get() = app.yoto
 private val updates get() = app.updates
 private var nfcEnabled by mutableStateOf(false)
 private var busy by mutableStateOf(false)
 private var message by mutableStateOf("")
 private var confirmDonor by mutableStateOf(false)
 private var confirmDirect by mutableStateOf(false)
 private val adapter by lazy { NfcAdapter.getDefaultAdapter(this) }
 private val protectedCards by lazy { getSharedPreferences("protected_cards", MODE_PRIVATE) }
 private val genericCards by lazy { getSharedPreferences("verified_generic_cards", MODE_PRIVATE) }
 private val historyPrefs by lazy { getSharedPreferences("write_history", MODE_PRIVATE) }
 private val generation = AtomicInteger()
 private var foreground = false
 private var topResumed = false

 private fun saveHistory(entries: List<WriteEntry>) {
  scan.history = entries.take(200)
  val rows = JSONArray()
  scan.history.forEach {
   rows.put(JSONObject().put("title", it.title).put("id", it.id ?: JSONObject.NULL)
    .put("time", it.time).put("method", it.method).put("payloadFingerprint", it.payloadFingerprint))
  }
  historyPrefs.edit().putString("entries", rows.toString()).apply()
 }

 private fun loadHistory() {
  scan.history = runCatching {
   val rows = JSONArray(historyPrefs.getString("entries", "[]"))
   (0 until rows.length()).map {
    val row = rows.getJSONObject(it)
    WriteEntry(row.getString("title"), if (row.isNull("id")) null else row.getString("id"),
     row.getLong("time"), row.getString("method"), row.opt("payloadFingerprint") as? String)
   }
  }.getOrDefault(emptyList())
 }

 private fun arm(mode: String, bytes: ByteArray? = null) {
  if (scanning.get()) return
  stopScan()
  scan.payload = bytes
  scan.mode = mode
  scan.title = when (mode) {
   "source" -> "Personal Yoto card"
   "inspect" -> "Read only"
   "format" -> "Format a blank card"
   "erase" -> "Erase a CardLAB-written card"
   else -> selected?.title ?: "Personal MYO playlist"
  }
  scan.method = if (mode == "source") "Donor copy" else "Experimental direct"
  scan.playlistId = if (mode == "write") selected?.id else null
  scan.status = when (mode) {
   "source" -> "Scan a card linked to your personal Yoto content."
   "inspect" -> "Scan a supported card."
   "format" -> "Scan a blank generic card to check compatibility."
   "erase" -> "Scan a generic card previously written by CardLAB."
   else -> "Scan a blank generic card. Initializing a blank card permanently sets its format bits."
  }
  enableReader()
 }

 private fun stopScan() {
  generation.incrementAndGet()
  scan.mode = ""
  scan.payload = null
  scan.donorTagId = null
  scan.overwrite = null
  scan.offer = null
  scan.recovery.set(null)
  scan.maintenanceOffer = null
  scan.maintenancePermission = null
  scan.maintenanceRecovery.set(null)
  scan.verified = false
  scan.retryRequired = false
  scan.inspection = null
  scan.lookingUpContent = false
  scan.written.clear()
  scan.count = 0
  adapter?.disableReaderMode(this)
 }

 private fun enableReader() {
  val nfc = adapter ?: return
  if (!foreground || !topResumed || scan.mode.isEmpty() || scan.readerPaused || scan.busy || !nfc.isEnabled) return
  val readerGeneration = generation.get()
  nfc.enableReaderMode(this, { tag -> runOnUiThread { handleTag(tag, readerGeneration) } },
   NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
   Bundle().apply { putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 150) })
 }

 private fun handleTag(tag: Tag, epoch: Int) {
  if (!foreground || !topResumed || epoch != generation.get() || scan.mode.isEmpty() || scan.readerPaused || scan.busy) return
  if (scan.mode == "write" && scan.donorTagId?.contentEquals(tag.id) == true) {
   // A phone can rediscover the source while it is still nearby. Keep waiting for a destination.
   runCatching { adapter?.ignore(tag, 250, null, null) }
   return
  }
  if (!scanning.compareAndSet(false, true)) return
  scan.busy = true
  val mode = scan.mode
  val bytes = scan.payload
  val donorsOnlyOverwrite = scan.method == "Donor copy"
  val allowedOverwrite = scan.overwrite
  scan.overwrite = null
  val recovery = scan.recovery.get()
  val maintenancePermission = scan.maintenancePermission
  val maintenanceRecovery = scan.maintenanceRecovery.get()
  val written = scan.written.toSet()

  app.scope.launch {
   var overwriteOffer: CardWrite.Permission? = null
   var maintenanceOffer: CardMaintenance.Permission? = null
   var mutated = recovery != null
   try {
    val outcome = withContext(Dispatchers.IO) {
     CardEngine(tag, mode in setOf("write", "format", "erase")).use { card ->
      when (mode) {
       "source" -> {
        val source = card.source()
        check(protectedCards.edit().putBoolean(card.uid, true).commit()) { "Could not protect this source card." }
        source
       }
       "inspect" -> card.inspect().let { details ->
        ScannedContent(details, knownGeneric = details.fingerprint != null &&
         genericCards.getString(card.uid, null) == details.fingerprint)
       }
       "format", "erase" -> {
        val operation = if (mode == "format") CardMaintenance.Operation.FORMAT else CardMaintenance.Operation.ERASE
        val result = card.maintain(operation, protectedCards.getBoolean(card.uid, false),
         genericCards.getString(card.uid, null), maintenancePermission, maintenanceRecovery,
         { epoch == generation.get() }, { maintenanceOffer = it }, { scan.maintenanceRecovery.set(it) })
        if (result == CardMaintenance.Result.VERIFIED && mode == "erase") genericCards.edit().remove(card.uid).apply()
        result
       }
       "write" -> {
        check(card.uid !in written) { "Already verified in this session. Present a different card." }
        val result = card.writeVerified(requireNotNull(bytes),
         protectedCards.getBoolean(card.uid, false), donorsOnlyOverwrite, allowedOverwrite, recovery,
         { epoch == generation.get() }, { overwriteOffer = it }, { mutated = true; scan.recovery.set(it) })
        if (result == CardWrite.Result.VERIFIED) {
         if (mutated) genericCards.edit().putString(card.uid, CardEngine.fingerprint(bytes)).apply()
         card.uid
        } else null
       }
       else -> error("Scan is not armed.")
      }
     }
    }
    when {
     outcome == CardMaintenance.Result.VERIFIED && epoch == generation.get() -> {
      scan.maintenanceRecovery.set(null)
      scan.maintenancePermission = null
      scan.verified = true
      scan.status = if (mode == "format") "Blank generic card formatted and verified." else "Content erased and empty memory verified."
     }
     maintenanceOffer != null && epoch == generation.get() -> {
      generation.incrementAndGet()
      scan.maintenanceOffer = maintenanceOffer
      scan.status = "Compatible generic card detected. No changes made."
     }
     mode == "write" && outcome is String -> {
      scan.recovery.set(null)
      scan.verified = true
      scan.status = "Card memory verified. Test playback separately on your Yoto."
      if (scan.written.add(outcome)) {
       scan.count = scan.written.size
       val fingerprint = if (scan.playlistId != null && CardEngine.contentId(bytes) == scan.playlistId) CardEngine.fingerprint(bytes) else null
       saveHistory(listOf(WriteEntry(scan.title, scan.playlistId, System.currentTimeMillis(), scan.method, fingerprint)) + scan.history)
      }
      }
     epoch == generation.get() && mode == "source" -> {
      generation.incrementAndGet()
      scan.payload = outcome as ByteArray
      scan.donorTagId = tag.id.clone()
      scan.mode = "sourceRead"
      scan.status = "Take the source card away from the phone before continuing."
     }
     epoch == generation.get() && mode == "inspect" -> {
      val inspected = (outcome as ScannedContent).withLocalData(client.library.value, scan.history)
      scan.inspection = inspected
      scan.status = "Read complete."
      val id = inspected.card.contentId
      if (id != null && client.connected.value) {
       scan.lookingUpContent = true
       lifecycleScope.launch {
        try {
         val metadata = client.scannedMetadata(id)
         if (epoch == generation.get() && metadata != null) {
          scan.inspection = inspected.copy(playlist = metadata.playlist, chapters = metadata.chapters,
           cached = false, source = "Exact content ID verified by Yoto")
         }
        } catch (cancelled: CancellationException) {
         throw cancelled
        } catch (_: Exception) {
         // Preserve the local result when lookup fails or access is denied.
        } finally {
         if (epoch == generation.get()) scan.lookingUpContent = false
        }
       }
      }
      }
     epoch == generation.get() && overwriteOffer != null -> {
      generation.incrementAndGet()
      scan.offer = overwriteOffer
      scan.status = if (overwriteOffer?.isClearedNdef == true) "Empty record detected with remaining data."
       else "Existing link detected. No changes made."
      }
    }
   } catch (error: Exception) {
    if (scan.maintenanceRecovery.get() != null) {
     scan.status = "Maintenance incomplete. Remove the card, then retry with the same card."
     scan.retryRequired = true
     generation.incrementAndGet()
    } else if (scan.recovery.get() != null) {
     scan.status = "Write incomplete. Remove the card, then retry with the same card to recover it."
     scan.retryRequired = true
     generation.incrementAndGet()
    } else if (epoch == generation.get()) {
     scan.retryRequired = true
     generation.incrementAndGet()
     scan.status = when (error) {
      is android.nfc.TagLostException -> "NFC communication lost during the scan. Remove the card and try again."
      is java.io.IOException, is IllegalArgumentException, is IllegalStateException ->
       error.message ?: "Could not read the card. Try again."
      else -> "Could not read the card. Try again."
     }
    }
   } finally {
    // Suppress a tag still in the field until it has been removed.
    if (foreground && topResumed) runCatching { adapter?.ignore(tag, 250, null, null) }
    scanning.set(false)
    scan.busy = false
   }
  }
 }

 private val nfcState = object : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
   if (intent.action != NfcAdapter.ACTION_ADAPTER_STATE_CHANGED) return
   nfcEnabled = adapter?.isEnabled == true
   if (nfcEnabled) enableReader() else generation.incrementAndGet()
  }
 }

 override fun onStart() {
  super.onStart()
  ContextCompat.registerReceiver(this, nfcState, IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED),
   ContextCompat.RECEIVER_EXPORTED)
 }
 override fun onStop() {
  unregisterReceiver(nfcState)
  super.onStop()
 }
 override fun onResume() {
  super.onResume()
  foreground = true
  nfcEnabled = adapter?.isEnabled == true
  enableReader()
 }
 override fun onPause() {
  scan.lookingUpContent = false
  foreground = false
  generation.incrementAndGet()
  adapter?.disableReaderMode(this)
  super.onPause()
 }
 override fun onWindowFocusChanged(hasFocus: Boolean) {
  super.onWindowFocusChanged(hasFocus)
  if (hasFocus) enableReader()
 }
 override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
  super.onTopResumedActivityChanged(isTopResumedActivity)
  topResumed = isTopResumedActivity
  if (topResumed) {
   enableReader()
  } else {
   generation.incrementAndGet()
   adapter?.disableReaderMode(this)
  }
 }

 private var artworkTarget by mutableStateOf<String?>(null)
 private var artworkAccount: String? = null
 private val artworkPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
  val id = artworkTarget
  val expected = artworkAccount
  artworkTarget = null
  artworkAccount = null
  if (uri != null && id != null && expected != null && selected?.id == id && page == "Library") {
   task {
    check(client.resolveProcessingAccount() == expected) { "Yoto account changed." }
    val token = client.managementTokenSupplier(expected)
    try {
     contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (failure: SecurityException) {
     throw IllegalStateException("Could not retain access to the selected image. Choose an image from local storage.", failure)
    }
    val gateway = YotoAudioGateway(token, { error("Audio upload is not used for artwork editing") },
     { reference -> uploadSelectedCover(this, reference, token) })
    gateway.updateArtwork(id, uri.toString())
    client.refreshLibrary()
    if (page == "Library" && selected?.id == id) {
     selected = client.library.value.playlists.firstOrNull { it.id == id } ?: selected
    }
    message = "Playlist artwork updated."
   }
  }
 }
 
 private val updateInstaller = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
  updates.installationFinished(it.resultCode)
 }
 private val login = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
  val data = result.data
  if (data == null) {
   message = "Yoto sign-in cancelled."
  } else {
   task {
    app.scope.async { runCatching { client.finishLogin(data) } }.await().getOrThrow()
    if (page !in setOf("Create", "Jobs", "Podcasts")) client.refreshLibrary()
    else app.scope.launch {
     try { client.refreshLibrary() }
     catch (cancelled: CancellationException) { throw cancelled }
     catch (_: Exception) { /* Management independently reports API failures. */ }
    }
   }
  }
 }

 private fun startLogin(manageContent: Boolean = false) {
  try {
   login.launch(client.loginIntent(manageContent))
  } catch (error: Exception) {
   message = "A compatible browser is needed to sign in to Yoto."
  }
 }

 private fun task(action: suspend () -> Unit) {
  if (busy) return
  busy = true
  lifecycleScope.launch {
   try {
    message = ""
    action()
   } catch (error: CancellationException) {
    throw error
   } catch (error: Exception) {
    message = if (error is IllegalStateException) error.message ?: "Yoto request failed."
     else "Yoto request failed. Check your connection or reconnect."
   } finally {
    busy = false
   }
  }
 }

 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  studioSeedId = savedInstanceState?.getString("studioSeedId")
  studioReturnPage = savedInstanceState?.getString("studioReturnPage") ?: "Home"
  detailFromCreation = savedInstanceState?.getBoolean("detailFromCreation") ?: false
  selected = client.library.value.playlists.firstOrNull { it.id == savedInstanceState?.getString("selectedPlaylist") }
  playlistIntegration.attach(app)
  playlistIntegration.returnPage = savedInstanceState?.getString("verifiedReturnPage") ?: "Create"
  if (savedInstanceState == null || scan.history.isEmpty()) loadHistory()
  page = savedInstanceState?.getString("page") ?: "Home"
  appearance = CardLabAppearance.fromPreference(getSharedPreferences("appearance", MODE_PRIVATE).getString("theme", null))
  settingsReturnPage = savedInstanceState?.getString("settingsReturnPage") ?: "Home"
  setContent { CardLabTheme(appearance) { Surface(Modifier.fillMaxSize()) { AppScreen() } } }
  updates.check()
  if (client.connected.value) task { client.refreshLibrary() }
 }

 override fun onSaveInstanceState(outState: Bundle) {
  outState.putString("page", page)
  outState.putString("settingsReturnPage", settingsReturnPage)
  outState.putString("studioSeedId", studioSeedId)
  outState.putString("studioReturnPage", studioReturnPage)
  outState.putBoolean("detailFromCreation", detailFromCreation)
  outState.putString("verifiedReturnPage", playlistIntegration.returnPage)
  outState.putString("selectedPlaylist", selected?.id)
  super.onSaveInstanceState(outState)
 }
 @Composable private fun AppScreen() {
  var query by rememberSaveable { mutableStateOf("") }; var ascending by rememberSaveable { mutableStateOf(true) }; var clear by remember { mutableStateOf(false) }; var showLicense by rememberSaveable { mutableStateOf(false) }
  val connected by client.connected.collectAsState()
  val library by client.library.collectAsState()
  val playlists = library.playlists
  if (page == "Studio" && scan.mode.isEmpty()) {
   StudioHost(playlists.firstOrNull { it.id == studioSeedId }, studioSession, onClose={
    studioSeedId = null
    page = studioReturnPage
   })
   return
  }
  LaunchedEffect(scan.mode, scan.busy, scan.readerPaused, nfcEnabled) {
   if (scan.mode.isNotEmpty() && scan.readerPaused) {
    adapter?.disableReaderMode(this@MainActivity)
   } else {
    enableReader()
   }
  }
  fun navigate(target:String) { selected=null; detailFromCreation=false; message=""; page=target }
  fun openSettings() { if (page != "Settings") { settingsReturnPage = page; navigate("Settings") } }
  fun startStudio(seed: Playlist?) {
   studioReturnPage = page
   studioSeedId = seed?.id
   studioSession.open(seed)
   page = "Studio"
  }
  fun openVerifiedPlaylist(id: String, design: Boolean) {
   task {
    val origin = page
    val key = requireNotNull(client.processingAccount.value)
    val snapshots = app.playlistProcessing.manager.snapshots.value.values
    check(playlistJobRows(snapshots, key).any { it.canOpenPlaylist && it.verifiedPlaylistId == id }) {
     "Open a verified playlist from your jobs."
    }
    client.refreshLibrary()
    check(client.processingAccount.value == key && !client.library.value.cached) {
     "Could not verify the playlist in your current Yoto account."
    }
    val playlist = client.library.value.playlists.firstOrNull { it.id == id }
     ?: error("Verified playlist is not in your current library.")
    if (page != origin) return@task
    if (design) startStudio(playlist) else {
     playlistIntegration.returnPage = origin
     detailFromCreation = true
     selected = playlist
     page = "Library"
    }
   }
  }
  fun closeDetail() { if (detailFromCreation) navigate(playlistIntegration.returnPage) else selected = null }
  fun finish(target:String) { if(!scanning.get()) {
   stopScan()
   navigate(if (target == "Home" && detailFromCreation) playlistIntegration.returnPage else target)
  } }
  Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
   BackHandler(scan.mode.isNotEmpty() || selected != null || page == "Settings" || page in setOf("History", "Card management", "Cards", "Create hub")) {
    when {
     scan.mode.isNotEmpty() -> finish("Home")
     selected != null -> closeDetail()
     page == "Settings" -> navigate(settingsReturnPage)
     page in setOf("History", "Card management") -> navigate("Cards")
     else -> navigate("Home")
    }
   }
   val identified = scan.inspection
   if (scan.mode == "inspect" && identified != null) {
    ReadCardResult(identified, scan.lookingUpContent, connected,
     onView = { identified.playlist?.let { stopScan(); navigate("Library"); selected = it } },
     onCopy = { stopScan(); selected = identified.playlist?.takeIf { identified.libraryMatch }; confirmDonor = true },
     onWrite = { finish("Library") },
     onDesign = { identified.playlist?.let { stopScan(); startStudio(it) } },
     onAgain = { arm("inspect") }, onExit = { finish("Home") })
   } else if(scan.mode.isNotEmpty()) {
    ScanPanel(scan.mode,scan.title,scan.status,scan.busy,scan.verified,null,scan.count,adapter!=null,nfcEnabled,scan.retryRequired,
     {startActivity(Intent(Settings.ACTION_NFC_SETTINGS))},
     {
      if (scan.awaitingDestination && !scan.busy && scan.payload != null) {
       generation.incrementAndGet()
       scan.mode = "write"
       scan.status = "Scan a blank generic card. Initialization permanently sets its format bits."
      }
     },
     {
      scan.status = if (scan.recovery.get() != null || scan.maintenanceRecovery.get() != null) "Present the same card to recover the operation."
       else "Present a card and hold it in place until the scan finishes."
      scan.retryRequired = false
     },
     { generation.incrementAndGet(); scan.verified=false; scan.status="Remove the previous card and present a different blank card."; enableReader() },
     {finish("Library")},{finish("Home")})
   } else {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
     if(page == "Home") BrandHeader()
     else if(page == "Settings") TextButton(onClick={navigate(settingsReturnPage)}) { Text("Back") }
     else Text("CardLAB", style=MaterialTheme.typography.titleMedium)
     if(page != "Settings") TextButton(onClick={openSettings()}){Text("Settings")}
    }
    if(message.isNotEmpty() && page !in setOf("Create","Jobs","Podcasts")) Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
     Text(message,color=MaterialTheme.colorScheme.error,modifier=Modifier.weight(1f))
     TextButton(onClick={message=""}){Text("Dismiss")}
    }
    if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    Column(Modifier.weight(1f)) {
     when(page) {
      "Home" -> Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
       Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min=86.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        ActionTile("Create a playlist","Import your audio",Mint,{navigate("Create")},Modifier.weight(1f).fillMaxHeight(),compact=true,marker="♫")
        ActionTile("Make a card","Choose a playlist",Butter,{navigate("Library")},Modifier.weight(1f).fillMaxHeight(),compact=true,marker="＋")
       }
       Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min=86.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        ActionTile("Design a label","Card Studio",Coral,{startStudio(null)},Modifier.weight(1f).fillMaxHeight(),compact=true,marker="✎")
        ActionTile("Read a card","Identify content",Mint,{selected=null;arm("inspect")},Modifier.weight(1f).fillMaxHeight(),compact=true,marker="⌁")
       }
       OutlinedButton(onClick={navigate("Jobs")},modifier=Modifier.fillMaxWidth()){Text("Processing jobs")}
       Text("Recent history",style=MaterialTheme.typography.titleLarge)
       if(scan.history.isEmpty()) Text("No verified writes yet.") else scan.history.take(3).forEach { HistoryRow(it) }
      }
      "Create hub" -> Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
       Text("Create",style=MaterialTheme.typography.headlineMedium)
       ActionTile("Create or resume playlist","Spotify, track list or local audio",Mint,{navigate("Create")},Modifier.fillMaxWidth(),marker="♫")
       ActionTile("Podcasts","Manage feeds and episodes",Butter,{navigate("Podcasts")},Modifier.fillMaxWidth(),marker="◉")
       OutlinedButton(onClick={playlistIntegration.returnPage="Create";navigate("Jobs")},modifier=Modifier.fillMaxWidth()){Text("Processing jobs")}
      }
      "Cards" -> Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
       Text("Cards",style=MaterialTheme.typography.headlineMedium)
       ActionTile("Write a card","Choose a playlist",Butter,{navigate("Library")},Modifier.fillMaxWidth(),marker="＋")
       Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        ActionTile("Read card","Identify content",Mint,{selected=null;arm("inspect")},Modifier.weight(1f),compact=true,marker="⌁")
        ActionTile("Copy card","Use a linked original",Coral,{selected=null;confirmDonor=true},Modifier.weight(1f),compact=true,marker="▤")
       }
       OutlinedButton(onClick={navigate("Card management")},modifier=Modifier.fillMaxWidth()){Text("Card management")}
       OutlinedButton(onClick={navigate("History")},modifier=Modifier.fillMaxWidth()){Text("Write history")}
       scan.history.take(3).forEach { HistoryRow(it) }
      }
      "Create", "Jobs", "Podcasts" -> ProductionPlaylistScreen(app, playlistIntegration, jobsOnly = page == "Jobs",
       podcastsOnly = page == "Podcasts",
       onPodcastJobs = { playlistIntegration.returnPage = "Podcasts"; navigate("Jobs") },
       onAuthorize = { message = ""; startLogin(true) },
       signInError = message.takeIf { it.isNotEmpty() },
       onExit = { if (page == "Jobs" && playlistIntegration.returnPage == "Podcasts") {
        playlistIntegration.returnPage = "Create"; navigate("Podcasts")
       } else navigate("Create hub") },
       onWriteCard = { openVerifiedPlaylist(it, false) },
       onDesignCard = { openVerifiedPlaylist(it, true) })
      "Library" -> if(selected==null) {
       Text("My playlists",style=MaterialTheme.typography.headlineMedium)
       Text(if(connected) "Yoto connected" else "Yoto not connected")
       if (library.cached) Text("Showing saved playlists.")
       if (connected && !busy && playlists.isEmpty() && message.isEmpty()) Text("No personal MYO playlists found.")
       Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        if(!connected) Button(onClick={startLogin()},enabled=!busy){Text("Connect Yoto")} else Button(onClick={task{client.refreshLibrary()}},enabled=!busy){Text("Refresh")}
        TextButton(onClick={ascending=!ascending}){Text(if(ascending) "A–Z" else "Z–A")}
       }
       OutlinedTextField(query,{query=it},label={Text("Search playlists")},modifier=Modifier.fillMaxWidth(),singleLine=true)
       val filtered=playlists.filter{it.title.contains(query,true)}.sortedBy{it.title.lowercase()}.let{if(ascending)it else it.reversed()}
       LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){items(filtered){p->PlaylistRow(p){selected=p}}}
      } else selected?.let { p -> Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
       TextButton(onClick={closeDetail()}){Text(if(detailFromCreation) "Back to playlist jobs" else "Back to library")}
       PlaylistRow(p){}
       OutlinedButton(onClick={task {
        val key = client.resolveProcessingAccount()
        if (page == "Library" && selected?.id == p.id) {
         artworkTarget = p.id
         artworkAccount = key
         artworkPicker.launch(arrayOf("image/jpeg", "image/png"))
        }
       }},enabled=connected && !busy,modifier=Modifier.fillMaxWidth()){Text("Change playlist artwork")}
       OutlinedButton(onClick={startStudio(p)},modifier=Modifier.fillMaxWidth()){Text("Design card sticker")}
       Text("Write to card",style=MaterialTheme.typography.headlineMedium)
       if (detailFromCreation) {
        Text("Use a personal donor card already linked to this playlist.")
       } else {
        Text("Direct writing is experimental. Use a blank generic card only. Test playback separately.")
        Button(onClick={confirmDirect=true},modifier=Modifier.fillMaxWidth()){Text("Try direct write")}
       }
       OutlinedButton(onClick={confirmDonor=true},modifier=Modifier.fillMaxWidth()){Text("Use linked donor")}
      } }
      "Card management" -> Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement=Arrangement.spacedBy(12.dp)) {
       Text("Card management", style=MaterialTheme.typography.headlineMedium)
       Text("Use compatible generic NFC cards. Each operation checks the card again after confirmation.")
       Button(onClick={arm("format")},modifier=Modifier.fillMaxWidth()){Text("Format blank card")}
       OutlinedButton(onClick={arm("erase")},modifier=Modifier.fillMaxWidth()){Text("Erase CardLAB-written card")}
       Text("Erase is available for cards verified by this build after writing. Existing links can also be replaced through the copy workflow.")
       TextButton(onClick={navigate("Cards")}){Text("Back")}
      }
      "History" -> Column(Modifier.fillMaxSize()) {
       Text("History",style=MaterialTheme.typography.headlineMedium)
       TextButton(onClick={clear=true},enabled=scan.history.isNotEmpty()){Text("Clear history")}
       if(scan.history.isEmpty()) Text("No verified writes yet.")
       LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)){items(scan.history){entry->HistoryRow(entry); val p=playlists.firstOrNull{it.id==entry.id}; if(p!=null) TextButton(onClick={page="Library";selected=p}){Text("Choose playlist again")}}}
      }
      "Settings" -> Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
       Text("Settings",style=MaterialTheme.typography.headlineMedium)
       Text(if(connected) "Yoto connected" else "Yoto not connected")
       if(connected) OutlinedButton(onClick={task{client.logout();selected=null}},enabled=!busy){Text("Sign out")} else Button(onClick={startLogin()},enabled=!busy){Text("Connect Yoto")}
       if(connected) OutlinedButton(onClick={startLogin(true)},enabled=!busy){Text("Reauthorize Yoto playlist access")}
       Text("Appearance",style=MaterialTheme.typography.titleLarge)
       CardLabAppearance.entries.forEach { option ->
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
         RadioButton(selected=appearance==option,onClick={
          appearance=option
          getSharedPreferences("appearance", MODE_PRIVATE).edit().putString("theme",option.name).apply()
         })
         Text(option.label)
        }
       }
       Text("Overwrite protection: scan and confirm each eligible card")
       updates.SettingsPanel(::startActivity) { updateInstaller.launch(it) }
       CompanionStatusPanel()
       Text("Independent Yoto companion")
       TextButton(onClick={showLicense=true}){Text("NFC license")}
      }
     }
    }
    if(page in setOf("Home","Library","Create hub","Cards","History","Card management") && selected==null) {
     NavigationBar { listOf("Home","Library","Create","Cards","Studio").forEach { target ->
      val active = when(target) {
       "Create" -> page == "Create hub"
       "Cards" -> page in setOf("Cards","History","Card management")
       else -> page == target
      }
      NavigationBarItem(selected=active,onClick={
       if(target=="Studio") startStudio(null)
       else navigate(if(target=="Create") "Create hub" else target)
      },icon={Text(when(target){"Home"->"⌂";"Library"->"♫";"Create"->"＋";"Cards"->"▤";else->"✎"})},label={Text(target)})
     } }
    }
   }
  }
  updates.Prompt(scan.mode.isEmpty() && !scan.busy && !busy && !confirmDonor && !confirmDirect && !clear && !showLicense, ::startActivity) { updateInstaller.launch(it) }
  if (showLicense) {
   val license = remember { assets.open("licenses/nfc-mit.txt").bufferedReader().use { it.readText() } }
   AlertDialog(onDismissRequest={showLicense=false}, title={Text("NFC memory policy")},
    text={Text(license, Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState()))},
    confirmButton={TextButton(onClick={showLicense=false}){Text("Done")}})
  }
  if (confirmDonor) AlertDialog(onDismissRequest={confirmDonor=false},title={Text("Copy a personal Yoto card")},
   text={Text("Confirm that the source is linked to your own Yoto content. Use a separate generic card as the destination.")},
   confirmButton={TextButton(onClick={confirmDonor=false;arm("source")}){Text("Scan my card")}},
   dismissButton={TextButton(onClick={confirmDonor=false}){Text("Cancel")}})
  if (confirmDirect) AlertDialog(onDismissRequest={confirmDirect=false},title={Text("Try experimental writing?")},
   text={Text("Use a blank generic card. Physical Yoto playback is unconfirmed.")},
   confirmButton={TextButton(onClick={
    confirmDirect=false
    selected?.let { playlist -> runCatching { arm("write", Payload.candidate(playlist.id)) }
     .onFailure { message=it.message ?: "Unsupported link." } }
   }){Text("Try on a blank card")}},
   dismissButton={TextButton(onClick={confirmDirect=false}){Text("Cancel")}})
  scan.maintenanceOffer?.let { permission ->
   val formatting = scan.mode == "format"
   fun cancelMaintenance() { scan.maintenanceOffer = null; scan.maintenancePermission = null; scan.retryRequired = true }
   AlertDialog(onDismissRequest={cancelMaintenance()},
    title={Text(if (formatting) "Format this blank card?" else "Erase this card?")},
    text={Text(if (formatting) "Formatting permanently sets this generic card’s NFC format bits."
     else "This permanently removes the current link from this specific generic card.")},
    confirmButton={TextButton(onClick={
     scan.maintenancePermission = permission
     scan.maintenanceOffer = null
     scan.status = "Remove the card, then present the same card to continue."
    }){Text(if (formatting) "Confirm format" else "Confirm erase")}},
    dismissButton={TextButton(onClick={cancelMaintenance()}){Text("Cancel")}})
  }
  scan.offer?.let { permission ->
   fun decline() { scan.offer=null; scan.overwrite=null; scan.status="Present a different generic card." }
   val cleared = permission.isClearedNdef
   AlertDialog(onDismissRequest={decline()},
    title={Text(if (cleared) "Reuse this cleared card?" else "Replace the existing link?",color=MaterialTheme.colorScheme.error)},
    text={Text(if (cleared) "The NDEF record is empty. Writing the new link will permanently replace the data remaining in the user memory. Only continue for your generic destination card."
     else "This permanently replaces the existing Yoto link with the copied MYO link. Only continue for your generic destination card.")},
    confirmButton={TextButton(onClick={
     scan.overwrite=permission
     scan.offer=null
     scan.status=if (cleared) "Remove and rescan the same generic card to write the new link."
      else "Remove and rescan the same generic card to replace its link."
    }){Text(if (cleared) "Reuse card" else "Confirm overwrite")}},
    dismissButton={TextButton(onClick={decline()}){Text("Use another card")}})
  }
  if(clear) AlertDialog(onDismissRequest={clear=false},title={Text("Clear write history?")},text={Text("Protected source cards will remain protected.")},confirmButton={TextButton(onClick={saveHistory(emptyList());clear=false}){Text("Clear")}},dismissButton={TextButton(onClick={clear=false}){Text("Cancel")}})
 }
 @Composable private fun HistoryRow(entry:WriteEntry) {
  Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { Text(entry.title,style=MaterialTheme.typography.titleMedium); Text(entry.method+" · "+DateFormat.getDateTimeInstance().format(Date(entry.time)),style=MaterialTheme.typography.bodySmall) } }
 }

}
