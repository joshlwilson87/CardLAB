package com.cardlab.android

import com.cardlab.android.tutorial.*
import android.os.Bundle
import com.cardlab.android.AppPage.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.content.Intent
import com.cardlab.android.nfc.GenericCardProvenance
import com.cardlab.android.nfc.YotoNdef
import com.cardlab.android.nfc.CardEngine
import com.cardlab.android.nfc.CardMaintenance
import java.util.concurrent.atomic.AtomicInteger
import androidx.activity.viewModels
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.compose.runtime.saveable.rememberSaveable
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.cardlab.android.nfc.CardWrite
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.verticalScroll
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.async

class MainActivity : ComponentActivity() {
 private var navigation by mutableStateOf(AppNavigation())
 private val page get() = navigation.current
 private var appearance by mutableStateOf(CardLabAppearance.System)
 private val studioSession by viewModels<StudioSession>()
 private val playlistIntegration by viewModels<PlaylistIntegrationModel>()
 private var studioReturnsToOrigin by mutableStateOf(false)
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
 private val protectedCards by lazy { getSharedPreferences(NfcRecords.DONORS.preferenceName, MODE_PRIVATE) }
 private val genericCards by lazy { getSharedPreferences(NfcRecords.DESTINATIONS.preferenceName, MODE_PRIVATE) }
 private val writeJournalStore by lazy { SessionStore(applicationContext, NfcRecords.WRITE_RECOVERY.preferenceName) }
 private val writeJournal by lazy { NfcWriteJournal(writeJournalStore::load, writeJournalStore::save, writeJournalStore::clear) }
 private val resetJournal by lazy { SessionStore(this, NfcRecords.RESET_RECOVERY.preferenceName) }
 private val historyPrefs by lazy { getSharedPreferences(NfcRecords.HISTORY.preferenceName, MODE_PRIVATE) }
 private val generation = AtomicInteger()
 private var foreground = false
 private var topResumed = false

 private fun resetNfcRecords() {
  if (!scanning.compareAndSet(false, true)) {
   message = "Finish the current NFC operation before resetting its records."
   return
  }
  try {
   stopScan()
   scan.title = ""
   scan.method = ""
   scan.playlistId = null
   scan.status = ""
   scan.history = emptyList()
   val cleared = NfcRecords.clearAll { name ->
    getSharedPreferences(name, MODE_PRIVATE).edit().clear().commit()
   }
   message = if (cleared) "Local NFC records reset."
    else "Some NFC records could not be saved as cleared. Try resetting them again."
  } finally {
   scanning.set(false)
  }
 }

 private fun destinationRecord(uid: String): String? {
  val stored = try { genericCards.getString(uid, null) } catch (_: ClassCastException) { null }
  val current = GenericCardProvenance.migrate(stored) ?: return null
  if (current != stored) genericCards.edit().putString(uid, current).commit()
  return current
 }

 private fun saveVerifiedDestination(permission: CardWrite.Permission) {
  val record = GenericCardProvenance.VERIFIED_EMPTY
  check(genericCards.edit().putString(permission.destinationUid(), record).commit()) {
   "Card data verified, but the destination record could not be saved. Retry saving the record."
  }
 }

 private fun prepareWriteRecovery() {
  val pending = try { writeJournal.pending() } catch (_: Exception) {
   scan.writeRecoveryPending = true
   scan.retryRequired = true
   scan.status = "Could not open saved write recovery. Discard it to start a new write."
   return
  } ?: return
  scan.writeRecoveryPending = true
  scan.retryRequired = true
  if (pending.verified) {
   try {
    writeJournal.reconcile(::saveVerifiedDestination)
    scan.writeRecoveryPending = false
    scan.retryRequired = false
    scan.status = "Saved the previously verified destination record. Present a generic card to write."
   } catch (_: Exception) {
    scan.status = "The card data was verified. Tap Try again to retry saving its destination record."
   }
  } else {
   scan.status = if (pending.permission.matchesPayload(scan.payload))
    "A confirmed write was interrupted. Retry with the same destination card."
   else "To recover the interrupted write, reopen the original playlist or use the original donor link. You can also discard the saved recovery."
  }
 }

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
   "reset" -> "Reset reusable card"
   else -> selected?.title ?: "Personal MYO playlist"
  }
  scan.method = if (mode == "source") "Donor copy" else "CardLAB write"
  scan.playlistId = if (mode == "write") selected?.id else null
  scan.status = when (mode) {
   "source" -> "Scan a card linked to your personal Yoto content."
   "inspect" -> "Scan a supported card."
   "format" -> "Scan a blank generic card to check compatibility."
   "reset" -> "Scan a reusable generic card to check whether it can be reset."
   else -> "Scan a compatible generic card you own. Initializing a blank card sets its format bits permanently."
  }
  if (mode == "reset") {
   try {
    scan.maintenanceRecovery.set(resetJournal.load()?.let(CardMaintenance::restoreReset))
    if (scan.maintenanceRecovery.get() != null) {
     scan.status = "A confirmed reset was interrupted. Continue with the same card."
     scan.retryRequired = true
    }
   } catch (_: Exception) {
    stopScan()
    message = "Could not open saved reset recovery. No card was changed."
    return
   }
  }
  if (mode == "write") prepareWriteRecovery()
  enableReader()
 }

 private fun stopScan() {
  generation.incrementAndGet()
  scan.mode = ""
  scan.payload = null
  scan.donorTagId = null
  scan.overwrite = null
  scan.offer = null
  scan.writeRecoveryPending = false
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
   scan.status = "This is the source used for this copy. Move it away and present a different destination."
   runCatching { adapter?.ignore(tag, 250, null, null) }
   return
  }
  if (!scanning.compareAndSet(false, true)) return
  scan.busy = true
  val mode = scan.mode
  val bytes = scan.payload
  val allowedOverwrite = scan.overwrite
  scan.overwrite = null
  val maintenancePermission = scan.maintenancePermission
  val maintenanceRecovery = scan.maintenanceRecovery.get()
  val written = scan.written.toSet()

  app.scope.launch {
   var overwriteOffer: CardWrite.Permission? = null
   var maintenanceOffer: CardMaintenance.Permission? = null
   var writeRecoveryPending = scan.writeRecoveryPending
   var writeVerified = false
   try {
    val outcome = withContext(Dispatchers.IO) {
     CardEngine(tag, mode in setOf("write", "format", "reset")).use { card ->
      when (mode) {
       "source" -> {
        val source = card.source()
        if (!GenericCardProvenance.isRecorded(destinationRecord(card.uid)))
         check(protectedCards.edit().putBoolean(card.uid, true).commit()) { "Could not protect this source card." }
        source
       }
       "inspect" -> card.inspect().let { details ->
        val record = destinationRecord(card.uid)
        val hasRecord = GenericCardProvenance.isRecorded(record)
        val pending = runCatching { writeJournal.pending() }.getOrNull()
           ?.takeIf { it.permission.destinationUid() == card.uid }
        val donor = protectedCards.getBoolean(card.uid, false)
        ScannedContent(details, knownGeneric = !details.legacy && hasRecord,
         protectedDonor = donor,
         destinationEligible = details.destinationEligible(donor, hasRecord),
         destinationPolicy = details.destinationPolicy(donor, hasRecord),
         destinationEvidence = when {
          details.formattedCleared && hasRecord -> "Verified destination; currently cleared"
          hasRecord -> "Verified destination on this installation"
          else -> "No UID-bound verified destination record on this installation"
         },
         writeRecovery = when (pending?.verified) {
          true -> "Read-back verified; destination record still being saved"
          false -> "Interrupted write; repeat the original write with this destination"
          null -> null
         })
       }
       "format", "reset" -> {
        val operation = if (mode == "format") CardMaintenance.Operation.FORMAT else CardMaintenance.Operation.RESET
        val write = writeJournal.reconcile(::saveVerifiedDestination)
        check(write?.permission?.destinationUid() != card.uid) {
         "This card has an interrupted write. Resume the original write or discard its recovery before maintenance."
        }
        val record = destinationRecord(card.uid)
        val result = card.maintain(operation, protectedCards.getBoolean(card.uid, false),
         record, maintenancePermission, maintenanceRecovery,
         { epoch == generation.get() }, { maintenanceOffer = it }, {
          if (operation == CardMaintenance.Operation.RESET && maintenanceRecovery == null)
           resetJournal.save(it.resetRecoverySnapshot())
          scan.maintenanceRecovery.set(it)
         })
        if (result == CardMaintenance.Result.VERIFIED && mode == "reset") {
         if (scan.maintenanceRecovery.get() != null || GenericCardProvenance.isRecorded(record)) {
          check(genericCards.edit().putString(card.uid, GenericCardProvenance.VERIFIED_EMPTY).commit() &&
           protectedCards.edit().remove(card.uid).commit()) { "Could not update local card associations." }
         }
         if (scan.maintenanceRecovery.get() != null) resetJournal.clear()
        }
        result
       }
       "write" -> {
        check(card.uid !in written) { "Already verified in this session. Present a different card." }
        val payload = requireNotNull(bytes)
        YotoNdef.validate(payload)
        val pending = writeJournal.reconcile(::saveVerifiedDestination)
        writeRecoveryPending = pending != null
        val recovery = pending?.permission
        check(recovery == null || recovery.matchesPayload(payload)) {
         "Reopen the original playlist or use the original donor link to recover this write. You can also discard the saved recovery."
        }
        var permission = recovery
        val result = card.writeVerified(payload,
         protectedCards.getBoolean(card.uid, false), destinationRecord(card.uid), allowedOverwrite, recovery,
         { epoch == generation.get() }, { overwriteOffer = it }, {
          // Re-persist the original authorization if this is a retry, never a partially written image.
          val original = permission ?: it
          writeJournal.begin(original)
          permission = original
          writeRecoveryPending = true
         })
        if (result == CardWrite.Result.VERIFIED) {
         writeVerified = true
         permission?.let { writeJournal.finish(it, ::saveVerifiedDestination) }
         writeRecoveryPending = false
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
      scan.status = if (mode == "format") "Blank generic card formatted and verified." else "All 48 user bytes checked. Empty NDEF verified."
     }
     maintenanceOffer != null && epoch == generation.get() -> {
      generation.incrementAndGet()
      scan.maintenanceOffer = maintenanceOffer
      scan.status = "MIFARE Ultralight EV1 · 48 user bytes · hardware checks passed. No changes made."
     }
     mode == "write" && outcome is String -> {
      scan.writeRecoveryPending = false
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
       else "Existing NFC content detected. No changes made."
      }
    }
   } catch (error: Exception) {
    if (scan.maintenanceRecovery.get() != null) {
     val reason = if (error is android.nfc.TagLostException) "NFC contact lost." else error.message ?: "NFC check failed."
     scan.status = "$reason Maintenance incomplete. Remove the card, then retry with the same card."
     scan.retryRequired = true
     generation.incrementAndGet()
    } else if (mode == "write" && writeRecoveryPending) {
     scan.writeRecoveryPending = true
     val reason = if (error is android.nfc.TagLostException) "NFC contact lost." else error.message.orEmpty()
     scan.status = if (writeVerified) reason.ifBlank { "Card data verified. Retry saving the destination record." }
      else reason.ifBlank { "Write interrupted." } + " Remove the card, then retry with the same card."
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
  playlistIntegration.active?.scheduleFolderRefresh()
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
  if (uri != null && id != null && expected != null && page in setOf(Library, PlaylistDetail)) {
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
    if (page == PlaylistDetail && selected?.id == id) {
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
    if (page !in setOf(Review, Jobs, Podcasts)) client.refreshLibrary()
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

 private var sharedPodcast by mutableStateOf<String?>(null)

 private fun receivePodcast(intent: Intent) {
  if (intent.action != Intent.ACTION_SEND || intent.type != "text/plain") return
  val link = spotifyPodcastLink(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()) ?: return
  sharedPodcast = "https://open.spotify.com/${link.kind}/${link.id}"
  navigation = navigation.select(CreateHub).open(Podcasts)
 }

 override fun onNewIntent(intent: Intent) {
  super.onNewIntent(intent)
  receivePodcast(intent)
  if (isCanvaReturnHint(intent)) studioSession.canvaReturnRequested = true
 }

 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  // Draw the themed background through the system bars consistently on Android 11+.
  enableEdgeToEdge()
  window.isNavigationBarContrastEnforced = false
  studioReturnsToOrigin = savedInstanceState?.getBoolean("studioReturnsToOrigin") ?: false
  val selection = savedInstanceState?.getString("selectedPlaylist")
  selected = client.library.value.playlists.firstOrNull { it.id == selection }
  artworkTarget = savedInstanceState?.getString("artworkTarget")
  artworkAccount = savedInstanceState?.getString("artworkAccount")
  playlistIntegration.attach(app)
  if (savedInstanceState == null || scan.history.isEmpty()) loadHistory()
  navigation = AppNavigation.restore(savedInstanceState?.getStringArrayList("navigation"))
  sharedPodcast = savedInstanceState?.getString("sharedPodcast")
  if (savedInstanceState == null) receivePodcast(intent)
  appearance = CardLabAppearance.fromPreference(getSharedPreferences("appearance", MODE_PRIVATE).getString("theme", null))
  if (isCanvaReturnHint(intent)) studioSession.canvaReturnRequested = true
  setContent {
   CardLabTheme(appearance) {
    val background = MaterialTheme.colorScheme.background
    SideEffect {
     val bars = WindowCompat.getInsetsController(window, window.decorView)
     val lightBackground = background.luminance() > 0.5f
     bars.isAppearanceLightStatusBars = lightBackground
     bars.isAppearanceLightNavigationBars = lightBackground
    }
    Surface(Modifier.fillMaxSize(), color = background) {
     val runtime = remember { GuideRuntime(GuideProgressStore(applicationContext)) }
     // Content and coach marks share the same full-window coordinate system.
     // Reserve system insets for the app once; the guide is a separate sibling overlay.
     GuideHost(runtime) {
      Box(Modifier.fillMaxSize().safeDrawingPadding()) { AppScreen() }
     }
    }
   }
  }
  updates.check()
  if (client.connected.value) task { client.refreshLibrary() }
 }

 override fun onSaveInstanceState(outState: Bundle) {
  outState.putStringArrayList("navigation", navigation.save())
  outState.putString("sharedPodcast", sharedPodcast)
  outState.putBoolean("studioReturnsToOrigin", studioReturnsToOrigin)
  outState.putString("artworkTarget", artworkTarget)
  outState.putString("artworkAccount", artworkAccount)
  outState.putString("selectedPlaylist", selected?.id)
  super.onSaveInstanceState(outState)
 }
 @Composable private fun AppScreen() {
  val guide = LocalGuideRuntime.current
  val guideProgress = guide?.progress
  val guidePlaylist = guide?.trackedPlaylistId
  LaunchedEffect(guideProgress, guidePlaylist, scan.mode, scan.playlistId, scan.verified) {
   if (guidePlaylist != null && guidePlaylist == scan.playlistId && scan.mode == "write" && (guideProgress?.guideId == SpotifyGuide.ID || guideProgress?.guideId == PodcastGuide.ID)) {
    val event = when (guideProgress?.stepId) {
     "write" -> "write.armed"
     "verify" -> if (scan.verified) "write.verified" else null
     else -> null
    }
    if (event != null) guide?.ticket()?.let { guide.accept(it, event) }
   }
  }
  var resetNfc by remember { mutableStateOf(false) }
  var clear by remember { mutableStateOf(false) }
  var showLicense by rememberSaveable { mutableStateOf(false) }
  var creationSource by rememberSaveable { mutableStateOf<String?>(null) }
  var reviewGuideAttempt by rememberSaveable { mutableStateOf<String?>(null) }
  var podcastGuideAttempt by rememberSaveable { mutableStateOf<String?>(null) }
  var studioGuideAttempt by rememberSaveable { mutableStateOf<String?>(null) }
  var recentIds by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
  var renameId by rememberSaveable { mutableStateOf<String?>(null) }
  var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
  val connected by client.connected.collectAsState()
  val library by client.library.collectAsState()
  val playlists = library.playlists
  val screens = rememberSaveableStateHolder()
  val processingAccount by client.processingAccount.collectAsState()
  val loginGeneration by client.loginChanges.collectAsState()
  var previousGuideAccount by remember { mutableStateOf(processingAccount) }
  LaunchedEffect(processingAccount) {
   if (previousGuideAccount != null && previousGuideAccount != processingAccount) guide?.pause()
   previousGuideAccount = processingAccount
  }
  var editSession by remember(loginGeneration, connected, processingAccount) { mutableStateOf<PlaylistEditSession?>(null) }
  var editedPlaylistId by remember(loginGeneration) { mutableStateOf<String?>(null) }
  var playlistRevision by remember { mutableStateOf(0) }
  val dashboard = page in setOf(Home, CreateHub)
  LaunchedEffect(dashboard, page, connected, loginGeneration) {
   if ((!dashboard && page != Settings) || !connected || !client.hasRememberedPlaylistAccount || processingAccount != null) return@LaunchedEffect
   try { app.preparePlaylistProcessing() }
   catch (cancelled: CancellationException) { throw cancelled }
   catch (_: Exception) { /* The dashboard stays usable when management access cannot be verified. */ }
  }
  val jobs = if (dashboard && processingAccount != null) {
   val jobSnapshots by app.playlistProcessing.manager.snapshots.collectAsState()
   remember(jobSnapshots, processingAccount) { playlistJobRows(jobSnapshots.values, processingAccount) }
  } else emptyList()
  val liveDraft = playlistIntegration.active?.takeIf { it.account == processingAccount }?.review?.review
  var savedDraftTitle by remember(processingAccount, dashboard) { mutableStateOf<String?>(null) }
  LaunchedEffect(processingAccount, dashboard, liveDraft) {
   savedDraftTitle = if (dashboard && liveDraft == null) processingAccount?.let { account ->
    withContext(Dispatchers.IO) { runCatching { PlaylistDraftStore(app, account).restore()?.title }.getOrNull() }
   } else null
  }
  val draftTitle = liveDraft?.title ?: savedDraftTitle
  val playlistId = selected?.id
  val belongsToLibrary = connected && playlists.any { it.id == playlistId }
  val cardActions = remember(playlistId, connected, playlists) { playlistCardActions(playlistId, connected, playlists) }
  var chapters by remember(page, playlistId, loginGeneration, belongsToLibrary, playlistRevision) { mutableStateOf(emptyList<String>()) }
  LaunchedEffect(page, playlistId, loginGeneration, belongsToLibrary, playlistRevision) {
   if (page == PlaylistDetail && belongsToLibrary && playlistId != null) {
    try { chapters = client.scannedMetadata(playlistId)?.chapters.orEmpty() }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { /* The library still supplies the playlist title and duration. */ }
   }
  }
  var linkedDesigns by remember(page, playlistId) { mutableStateOf(emptyList<StudioDesign>()) }
  LaunchedEffect(page, playlistId) {
   if (page == PlaylistDetail && playlistId != null) {
    try { linkedDesigns = StudioStore(app).list().filter { it.playlistId == playlistId } }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { /* A project load failure cannot prevent reading or writing a card. */ }
   }
  }
  LaunchedEffect(loginGeneration) {
   renameId = null
   deleteId = null
  }
  LaunchedEffect(connected) {
   if (!connected) {
    if (page != Settings) selected = null
    recentIds = emptyList()
    renameId = null
    deleteId = null
   }
  }
  LaunchedEffect(scan.mode, scan.busy, scan.readerPaused, nfcEnabled) {
   if (scan.mode.isNotEmpty() && scan.readerPaused) {
    adapter?.disableReaderMode(this@MainActivity)
   } else {
    enableReader()
   }
  }
  fun back() {
   if (page == Review) creationSource = null
   navigation = navigation.back()
   if (!navigation.contains(PlaylistDetail)) selected = null
   message = ""
  }
  fun navigate(target: AppPage) { message = ""; navigation = navigation.open(target) }
  fun selectTab(target: AppPage) {
   selected = null
   message = ""
   studioReturnsToOrigin = false
   navigation = navigation.select(target)
  }
  fun openDetail(playlist: Playlist) {
   recentIds = (listOf(playlist.id) + recentIds).distinct().take(12)
   selected = playlist
   navigate(PlaylistDetail)
  }
  fun startStudio(seed: Playlist?, design: StudioDesign? = null, guideAttempt: String? = null) {
   studioGuideAttempt = guideAttempt
   studioReturnsToOrigin = seed != null || design != null
   if (design == null) studioSession.open(seed) else studioSession.editor = StudioEditorState(design)
   navigate(Studio)
  }
  fun openCreation(source: String? = null, guideAttempt: String? = null) {
   reviewGuideAttempt = guideAttempt
   creationSource = source
   navigate(Review)
  }
  // Only dedicated creation entry points start the isolated Spotify guide.
  fun openSpotifyEntry(source: String? = null) {
   val runtime = guide
   if (runtime != null && runtime.progress?.guideId == SpotifyGuide.ID && runtime.step?.id == "start") {
    val facts = if (connected && processingAccount != null) setOf("yoto.ready") else emptySet()
    val ticket = runtime.ticket()
    if (ticket != null && runtime.accept(ticket, "creation.opened", facts)) {
     openCreation("spotify", runtime.attemptId)
     return
    }
   }
   openCreation(source)
  }
  fun openPodcasts(guideAttempt: String? = null) {
   podcastGuideAttempt = guideAttempt
   navigate(Podcasts)
  }
  var showGuides by rememberSaveable { mutableStateOf(false) }
  fun launchGuide(id: String, resume: Boolean) {
   val runtime = guide ?: return
   val definition = GuideCatalog.entries.firstOrNull { it.definition.id == id }?.definition ?: return
   val facts = if (connected && processingAccount != null) setOf("yoto.ready") else emptySet()
   if (resume) {
    if (!runtime.resume(definition, facts)) return
   } else runtime.start(definition, facts)
   showGuides = false
   when (id) {
    SpotifyGuide.ID, PodcastGuide.ID -> when (runtime.step?.id) {
     "start" -> selectTab(Home)
     "processing", "open" -> navigate(Jobs)
     "write", "verify", "finish" -> {
      val tracked = playlists.firstOrNull { it.id == runtime.trackedPlaylistId }
      if (tracked != null) openDetail(tracked) else {
       runtime.pause()
       navigate(Library)
       message = "Guided playlist unavailable. Refresh your library and resume from Home Guides."
      }
     }
     else -> if (id == SpotifyGuide.ID) {
      val source = if (runtime.step?.id in setOf("yoto", "spotify", "choose")) "spotify" else null
      playlistIntegration.active?.takeIf { it.account == processingAccount }?.let { owner ->
       owner.selectReviewAttempt(runtime.attemptId)
       if (source == null) owner.currentReview.page = "review"
      }
      openCreation(source, runtime.attemptId)
     } else openPodcasts(runtime.attemptId)
    }
    else -> {
      if (resume && runtime.step?.id != "select" &&
          (studioSession.editor == null || studioGuideAttempt != runtime.attemptId)) {
       // Do not resume a tutorial inside an unrelated open design.
       runtime.start(definition, facts)
       startStudio(null, guideAttempt = runtime.attemptId)
      } else if (resume && studioSession.editor != null && studioGuideAttempt == runtime.attemptId) navigate(Studio)
      else startStudio(null, guideAttempt = runtime.attemptId)
    }
   }
  }
  if (showGuides && guide != null) {
   BackHandler { showGuides = false }
   GuidesScreen(GuideCatalog.entries, guide.savedProgress(GuideCatalog.entries),
    onStart = { launchGuide(it, false) }, onResume = { launchGuide(it, true) },
    onClose = { showGuides = false }, modifier = Modifier)
   return
  }
  fun libraryAction(playlist: Playlist, action: LibraryAction) {
   if (busy || !connected || playlists.none { it.id == playlist.id }) return
   when (action) {
    LibraryAction.EDIT -> task {
     check(!playlist.podcast) { "Podcast playlists cannot be edited as audio tracks." }
     val origin = navigation
     val account = client.resolveProcessingAccount()
     val preparation = AndroidAudioPreparation(AudioCompatibilityPolicy { yotoPreparedAudioMime(it) != null }, NativeAacConverter())
     val gateway = YotoAudioGateway(client.managementTokenSupplier(account), { file ->
      requireNotNull(yotoPreparedAudioMime(preparation.format(file)))
     })
     val editor = try {
      PlaylistEditSession.open(gateway, playlist.id, account) { client.processingAccount.value }
     } catch (_: IllegalArgumentException) {
      throw IllegalStateException("This playlist uses an unsupported track format. It has not been changed.")
     } catch (_: org.json.JSONException) {
      throw IllegalStateException("This playlist uses an unsupported track format. It has not been changed.")
     }
     if (navigation == origin && client.processingAccount.value == account) editSession = editor
    }
    LibraryAction.WRITE -> {
     openDetail(playlist)
     val actions = playlistCardActions(playlist.id, connected, playlists)
     if (actions.directPayload != null) confirmDirect = true else if (actions.canUseDonor) confirmDonor = true
    }
    LibraryAction.DESIGN -> startStudio(playlist)
    LibraryAction.RENAME -> renameId = playlist.id
    LibraryAction.DELETE -> deleteId = playlist.id
    LibraryAction.ARTWORK -> task {
     val origin = navigation
     val key = client.resolveProcessingAccount()
     if (navigation == origin) {
      artworkTarget = playlist.id
      artworkAccount = key
      artworkPicker.launch(arrayOf("image/jpeg", "image/png"))
     }
    }
   }
  }
  fun openVerifiedPlaylist(id: String, design: Boolean) {
   task {
    val origin = navigation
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
    if (navigation != origin) return@task
    if (design) startStudio(playlist) else openDetail(playlist)
   }
  }
  fun finishScan() { if (!scanning.get()) { stopScan(); message = "" } }
  fun showLibraryAfterScan() { if (!scanning.get()) { finishScan(); navigate(Library) } }
  BackHandler(scan.mode.isNotEmpty() || navigation.canGoBack) {
   if (scan.mode.isNotEmpty()) finishScan() else back()
  }
  LaunchedEffect(studioSession.canvaReturnRequested, page, scan.mode) {
   if (studioSession.canvaReturnRequested && page != Studio && scan.mode.isEmpty()) {
    studioReturnsToOrigin = true
    navigate(Studio)
   }
  }
  editSession?.let { editor ->
   val preparation = remember(editor) { AndroidAudioPreparation(AudioCompatibilityPolicy { yotoPreparedAudioMime(it) != null }, NativeAacConverter()) }
   val picker = rememberPlaylistEditAudioPicker(preparation)
   val owner = playlistIntegration.active?.takeIf { it.account == processingAccount }
   var reviewRequest by remember(editor) { mutableStateOf<kotlinx.coroutines.CompletableDeferred<PlaylistReview?>?>(null) }
   val request = reviewRequest
   if (request != null && owner != null) {
    PlaylistEditSpotifyDialog(owner) { request.complete(it) }
   }
   Column(Modifier.fillMaxSize()) {
    PlaylistEditHost(editor, picker, allowLiveSave = connected, onExit = { editSession = null }, onSaved = {
     editSession = null
     editedPlaylistId = editor.draft.id
     playlistRevision++
     task {
      client.refreshLibrary()
      selected = selected?.let { old -> client.library.value.playlists.firstOrNull { it.id == old.id } ?: old }
      message = "Playlist updated. Existing printed labels are unchanged."
     }
    }, engine = app.playlistProcessing.engine, reviewSpotify = if (owner == null) null else ({
     val deferred = kotlinx.coroutines.CompletableDeferred<PlaylistReview?>()
     reviewRequest = deferred
     try { deferred.await() } finally { reviewRequest = null; deferred.cancel() }
    }))
   }
   return
  }
  if (page == Studio && scan.mode.isEmpty()) {
   screens.SaveableStateProvider(studioGuideAttempt?.let { "Studio.guide.$it" } ?: Studio.name) {
    StudioHost(studioSession, playlists = playlists,
     returnAfterEditor = studioReturnsToOrigin,
     onClose = ::back,
     hubHeader = { HubHeader(Studio.title, onBack = if (navigation.canGoBack) ::back else null,
      onSettings = { navigate(Settings) }) },
     hubNavigation = { AppTabs(Studio) { if (it != Studio) selectTab(it) } },
     guideAttemptId = studioGuideAttempt,
     loadTrackTitles = { id -> client.scannedMetadata(id, includeTracklist = true)?.tracklist.orEmpty() })
   }
   return
  }
  Column(Modifier.fillMaxSize()) {
   Column(Modifier.weight(1f).padding(start = 16.dp, end = 16.dp, top = CardLabPageTopPadding), verticalArrangement = Arrangement.spacedBy(6.dp)) {
   val identified = scan.inspection
   if (scan.mode == "inspect" && identified != null) {
    ReadCardResult(identified, scan.lookingUpContent, connected,
     onView = { identified.playlist?.let { stopScan(); openDetail(it) } },
     onCopy = { stopScan(); selected = identified.playlist?.takeIf { identified.libraryMatch }; confirmDonor = true },
     onWrite = ::showLibraryAfterScan,
     onDesign = { identified.playlist?.let { stopScan(); startStudio(it) } },
     onAgain = { arm("inspect") }, onExit = ::finishScan)
   } else if(scan.mode.isNotEmpty()) {
    ScanPanel(scan.mode,scan.title,scan.status,scan.busy,scan.verified,null,scan.count,adapter!=null,nfcEnabled,scan.retryRequired,
     {startActivity(Intent(android.provider.Settings.ACTION_NFC_SETTINGS))},
     {
      if (scan.awaitingDestination && !scan.busy && scan.payload != null) {
       generation.incrementAndGet()
       scan.mode = "write"
       scan.status = "Scan a compatible generic card you own. Initializing a blank card sets its format bits permanently."
       prepareWriteRecovery()
      }
     },
     {
      if (scan.mode == "write" && scan.writeRecoveryPending &&
          runCatching { writeJournal.pending()?.verified == true }.getOrDefault(false)) {
       prepareWriteRecovery()
      } else {
       scan.status = if (scan.writeRecoveryPending || scan.maintenanceRecovery.get() != null) "Present the same card to recover the operation."
        else "Present a card and hold it in place until the scan finishes."
       scan.retryRequired = false
      }
     },
     { generation.incrementAndGet(); scan.verified=false; scan.status="Remove the previous card and present a different blank card."; enableReader() },
     ::showLibraryAfterScan, ::finishScan, if (scan.mode == "reset" && scan.maintenanceRecovery.get() != null) ({
      if (runCatching { resetJournal.clear() }.isSuccess) stopScan()
      else scan.status = "Could not discard the saved reset recovery. No card was changed."
     }) else if (scan.mode == "write" && scan.writeRecoveryPending) ({
      if (runCatching { writeJournal.discard() }.isSuccess) stopScan()
      else scan.status = "Could not discard the saved write recovery. No card was changed."
     }) else null)
   } else {
    val ownsHeader = page in setOf(Review, Podcasts, Jobs)
    if (page == Home) HomeHeader { navigate(Settings) }
    else HubHeader(
     page.title,
     onBack = if (navigation.canGoBack && !ownsHeader) ::back else null,
     onSettings = if (page == Settings || ownsHeader) null else ({ navigate(Settings) }),
     showTitle = !ownsHeader
    )
    if(message.isNotEmpty() && page !in setOf(Review, Jobs, Podcasts)) Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
     Text(message,color=MaterialTheme.colorScheme.error,modifier=Modifier.weight(1f))
     TextButton(onClick={message=""}){Text("Dismiss")}
    }
    if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    val screenStateKey = when (page) {
     Review -> reviewGuideAttempt?.let { "Review.guide.$it" }
     Podcasts -> podcastGuideAttempt?.let { "Podcasts.guide.$it" }
     else -> null
    } ?: page.name
    screens.SaveableStateProvider(screenStateKey) {
    Column(Modifier.weight(1f)) {
     when(page) {
      Home -> {
       val setupPrefs = remember { getSharedPreferences("setup", MODE_PRIVATE) }
       var showSetup by rememberSaveable {
        mutableStateOf(!setupPrefs.getBoolean("connections_seen", false) &&
         runCatching { packageManager.getPackageInfo(packageName, 0).let { it.firstInstallTime == it.lastUpdateTime } }.getOrDefault(false))
       }
       Column {
        if (showSetup) {
         Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(onClick = {
           setupPrefs.edit().putBoolean("connections_seen", true).apply()
           showSetup = false
           navigate(Settings)
          }) { Text("Set up connections and SealEx") }
          TextButton(onClick = {
           setupPrefs.edit().putBoolean("connections_seen", true).apply()
           showSetup = false
          }) { Text("Later") }
         }
        }
        OutlinedButton(onClick = { guide?.pause(); showGuides = true }, modifier = Modifier.fillMaxWidth()) { Text("Guides") }
        HomeHub(
       draftTitle, jobs, recentLibraryItems(playlists, recentIds), onCreate = { openSpotifyEntry() },
       onWrite = { navigate(Library) },
       onStudio = { startStudio(null, StudioTemplates.create("New card", null)) }, onJobs = { navigate(Jobs) },
       onPodcasts = { openPodcasts() }, onResume = { openCreation() }, onOpen = ::openDetail)
       }
      }
      CreateHub -> CreateHubContent(draftTitle, jobs,
       onSpotify = { openSpotifyEntry("spotify") }, onAudio = { openCreation("audio") }, onPlaylist = { openCreation() },
       onPodcasts = { openPodcasts() }, onJobs = { navigate(Jobs) })
      Cards -> CardsHub(onWrite = { navigate(Library) }, onRead = { selected = null; arm("inspect") },
       onManage = { navigate(CardManagement) }, onReset = { selected = null; arm("reset") })
      Review, Jobs, Podcasts -> ProductionPlaylistScreen(app, playlistIntegration, jobsOnly = page == Jobs,
       podcastsOnly = page == Podcasts, sharedPodcast = sharedPodcast, onOpenJobs = { navigate(Jobs) }, onSettings = { navigate(Settings) },
       onAuthorize = { message = ""; startLogin(true) }, signInError = message.takeIf { it.isNotEmpty() },
       onExit = ::back, onWriteCard = { openVerifiedPlaylist(it, false) }, onDesignCard = { openVerifiedPlaylist(it, true) },
        creationSource = creationSource, reviewGuideAttempt = reviewGuideAttempt,
        podcastGuideAttempt = podcastGuideAttempt,
        onCreationSourceHandled = { creationSource = null })
      Library -> LibraryScreen(library, connected, busy, onConnect = { startLogin() },
       onRefresh = { task { client.refreshLibrary() } }, onOpen = ::openDetail, onAction = ::libraryAction)
      PlaylistDetail -> {
       val playlist = playlists.firstOrNull { it.id == playlistId } ?: selected
       if (playlist == null) Text("Open a playlist from your library.")
       else {
        if (belongsToLibrary && !playlist.podcast) OutlinedButton(onClick = { libraryAction(playlist, LibraryAction.EDIT) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Edit playlist") }
        if (editedPlaylistId == playlist.id && linkedDesigns.isNotEmpty()) {
         Text("Track order or titles may have changed. Refresh any printed tracklist in Studio.", style = MaterialTheme.typography.bodySmall)
         linkedDesigns.forEach { design ->
          TextButton(onClick = {
           startStudio(playlist, design)
           studioSession.editor?.side(true)
          }) { Text("Review rear label: ${design.title}") }
         }
        }
        PlaylistDetailContent(playlist, chapters, scan.history, linkedDesigns,
        cardActions = cardActions, canEdit = belongsToLibrary && !busy,
        onLibraryAction = { libraryAction(playlist, it) }, onNewDesign = { startStudio(playlist) },
        onDesign = { startStudio(playlist, it) },
        onDirect = { confirmDirect = true }, onDonor = { confirmDonor = true }, onHistory = { navigate(History) })
       }
      }
      CardManagement -> Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
       OutlinedButton(onClick={selected = null; confirmDonor = true},modifier=Modifier.fillMaxWidth()){Text("Copy a card")}
       OutlinedButton(onClick={arm("format")},modifier=Modifier.fillMaxWidth()){Text("Format a blank card")}
       OutlinedButton(onClick={navigate(History)},modifier=Modifier.fillMaxWidth()){Text("Write history")}
      }
      History -> Column(Modifier.fillMaxSize()) {
       TextButton(onClick={clear=true},enabled=scan.history.isNotEmpty()){Text("Clear history")}
       if(scan.history.isEmpty()) Text("No verified writes yet.")
       LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)){items(scan.history){entry->HistoryRow(entry); val p=playlists.firstOrNull{it.id==entry.id}; if(p!=null) TextButton(onClick={openDetail(p)}){Text("Choose playlist again")}}}
      }
      Settings -> Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
       Text("Connections", style = MaterialTheme.typography.titleLarge)
       Text(if (connected) "Yoto connected" else "Yoto not connected")
       if(connected) OutlinedButton(onClick={task{client.logout();selected=null}},enabled=!busy){Text("Sign out")} else Button(onClick={startLogin()},enabled=!busy){Text("Connect Yoto")}
       if(connected) OutlinedButton(onClick={startLogin(true)},enabled=!busy){Text("Reauthorize Yoto playlist access")}
       val spotifyOwner = playlistIntegration.active?.takeIf { it.account == processingAccount }
       if (spotifyOwner != null) SpotifyConnectionSettings(spotifyOwner)
       else Text("Connect with Yoto playlist access to manage Spotify here.", style = MaterialTheme.typography.bodySmall)
       var showCanvaConnection by rememberSaveable { mutableStateOf(false) }
       OutlinedButton(onClick = { showCanvaConnection = true }) { Text("Canva connection") }
       if (showCanvaConnection) {
        val context = this@MainActivity
        val connectionDesign = remember { StudioDesign(title = "Canva connection") }
        val studioStore = remember(context) { StudioStore(context) }
        StudioCanvaDialog(connectionDesign, false, studioStore, playlist = null, loadCover = { null },
         onChange = {}, onClose = { showCanvaConnection = false },
         entry = StudioCanvaEntry.Settings, connectionOnly = true)
       }
       YouTubeVideoSettings()
       SealSetupSettings(spotifyOwner)
       PublicVideoShareSettings()
       HorizontalDivider()
       Text("Appearance",style=MaterialTheme.typography.titleLarge)
       Column(Modifier.selectableGroup()) {
        CardLabAppearance.entries.forEach { option ->
         Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
          .selectable(selected = appearance == option, role = Role.RadioButton, onClick = {
           appearance = option
           getSharedPreferences("appearance", MODE_PRIVATE).edit().putString("theme", option.name).apply()
          }).padding(horizontal = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
          RadioButton(selected = appearance == option, onClick = null)
          Text(option.label, Modifier.padding(start = 12.dp))
         }
        }
       }
       HorizontalDivider()
       Text("Updates", style = MaterialTheme.typography.titleLarge)
       updates.SettingsPanel(::startActivity) { updateInstaller.launch(it) }
       HorizontalDivider()
       Text("Advanced", style = MaterialTheme.typography.titleLarge)
       OutlinedButton(onClick={resetNfc=true}, enabled=!scan.busy){Text("Reset NFC records")}
       CompanionStatusPanel()
       TextButton(onClick={showLicense=true}){Text("NFC license")}
      }
      Studio -> Unit // Studio supplies its own editor and print navigation.
     }
    }
    }
   }
   }
   val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
   if (!keyboardVisible && scan.mode.isEmpty() && page in AppPage.destinations) AppTabs(page, ::selectTab)
  }
  playlists.firstOrNull { it.id == renameId }?.let { target ->
   var title by rememberSaveable(target.id) { mutableStateOf(target.title) }
   AlertDialog(onDismissRequest = { renameId = null }, title = { Text("Rename") },
    text = { OutlinedTextField(title, { title = it.take(MYO_TITLE_MAX) }, label = { Text("Name") }, singleLine = true) },
    confirmButton = { TextButton(enabled = !busy && title.isNotBlank() && title.trim() != target.title, onClick = {
     renameId = null
     val newTitle = title.trim()
     task {
      val account = client.resolveProcessingAccount()
      YotoAudioGateway(client.managementTokenSupplier(account), { error("No audio upload") }).rename(target.id, newTitle)
      client.refreshLibrary()
      selected?.takeIf { it.id == target.id }?.let { selected = it.copy(title = newTitle) }
      message = "Name updated in Yoto."
     }
    }) { Text("Save name") } },
    dismissButton = { TextButton(onClick = { renameId = null }) { Text("Cancel") } })
  }
  playlists.firstOrNull { it.id == deleteId }?.let { target ->
   AlertDialog(onDismissRequest = { deleteId = null }, title = { Text("Delete ${target.title}?") },
    text = { Text("This removes the item from your Yoto account and can affect cards linked to it.") },
    confirmButton = { TextButton(enabled = !busy, onClick = {
     deleteId = null
     task {
      val account = client.resolveProcessingAccount()
      YotoAudioGateway(client.managementTokenSupplier(account), { error("No audio upload") }).delete(target.id)
      recentIds = recentIds.filterNot { it == target.id }
      if (page == PlaylistDetail && selected?.id == target.id) back()
      client.refreshLibrary()
      message = "Deleted from Yoto."
     }
    }) { Text("Delete from Yoto") } },
    dismissButton = { TextButton(onClick = { deleteId = null }) { Text("Cancel") } })
  }
  updates.Prompt(scan.mode.isEmpty() && !scan.busy && !busy && !confirmDonor && !confirmDirect && !clear && !resetNfc && !showLicense && renameId == null && deleteId == null, ::startActivity) { updateInstaller.launch(it) }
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
  if (confirmDirect) AlertDialog(onDismissRequest={confirmDirect=false},title={Text("Write to card")},
   text={Text("Use a compatible generic card you own. CardLAB checks that this playlist is in your current Yoto library before writing. Initialising a blank card permanently sets its NFC format bits.")},
   confirmButton={TextButton(onClick={
    confirmDirect=false
    val playlistId = selected?.id
    val accountGeneration = client.loginChanges.value
    task {
     client.refreshLibrary()
     if (page != PlaylistDetail || selected?.id != playlistId || client.loginChanges.value != accountGeneration) return@task
     val library = client.library.value
     check(!library.cached) { "Connect to Yoto to verify your current library before writing." }
     val payload = playlistCardActions(playlistId, client.connected.value, library.playlists).directPayload
      ?: error("Choose an eligible playlist in your current Yoto library.")
     arm("write", payload)
    }
   }){Text("Scan card")}},
   dismissButton={TextButton(onClick={confirmDirect=false}){Text("Cancel")}})
  scan.maintenanceOffer?.let { permission ->
   val formatting = scan.mode == "format"
   fun cancelMaintenance() { scan.maintenanceOffer = null; scan.maintenancePermission = null; scan.retryRequired = true }
   AlertDialog(onDismissRequest={cancelMaintenance()},
    title={Text(if (formatting) "Format this blank card?" else "Reset this reusable card?")},
    text={Text(if (formatting) "Formatting permanently sets this generic card’s NFC format bits."
     else "I own this generic card and want to clear all 48 user bytes. CardLAB will restore and verify an empty NDEF area.")},
    confirmButton={TextButton(onClick={
     scan.maintenancePermission = permission
     scan.maintenanceOffer = null
     scan.status = "Remove the card, then present the same card to continue."
    }){Text(if (formatting) "Confirm format" else "Confirm reset")}},
    dismissButton={TextButton(onClick={cancelMaintenance()}){Text("Cancel")}})
  }
  scan.offer?.let { permission ->
   fun decline() { scan.offer=null; scan.overwrite=null; scan.status="Present a different generic card." }
   val cleared = permission.isClearedNdef
   AlertDialog(onDismissRequest={decline()},
    title={Text(if (cleared) "Reuse this cleared card?" else "Replace the existing NFC content?",color=MaterialTheme.colorScheme.error)},
    text={Text(if (cleared) "The card is blank or cleared. Writing the new link will replace any remaining data in the user area. Only continue for your generic destination card."
     else "This replaces the existing content on the card. Continue only if this is your reusable card.")},
    confirmButton={TextButton(onClick={
     scan.overwrite=permission
     scan.offer=null
     scan.status=if (cleared) "Remove and rescan the same generic card to write the new link."
      else "Remove and rescan the same generic card to replace its link."
    }){Text(if (cleared) "Reuse card" else "Confirm overwrite")}},
    dismissButton={TextButton(onClick={decline()}){Text("Use another card")}})
  }
  if (resetNfc) AlertDialog(onDismissRequest={resetNfc=false}, title={Text("Reset NFC records?")},
   text={Text("This deletes local NFC history, donor flags, verified destinations, fingerprints and saved recovery. Your connections, designs, playlists and other app data stay intact. This does not change physical cards.")},
   confirmButton={TextButton(onClick={resetNfc=false;resetNfcRecords()}){Text("Reset NFC records")}},
   dismissButton={TextButton(onClick={resetNfc=false}){Text("Cancel")}})
  if(clear) AlertDialog(onDismissRequest={clear=false},title={Text("Clear write history?")},text={Text("Protected source cards will remain protected.")},confirmButton={TextButton(onClick={saveHistory(emptyList());clear=false}){Text("Clear")}},dismissButton={TextButton(onClick={clear=false}){Text("Cancel")}})
 }
 @Composable private fun HistoryRow(entry:WriteEntry) {
  Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { Text(entry.title,style=MaterialTheme.typography.titleMedium); Text((if (entry.method == "Experimental direct") "CardLAB write" else entry.method)+" · "+DateFormat.getDateTimeInstance().format(Date(entry.time)),style=MaterialTheme.typography.bodySmall) } }
 }

}
