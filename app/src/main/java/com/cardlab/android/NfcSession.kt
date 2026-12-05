package com.cardlab.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.cardlab.android.nfc.CardWrite
import com.cardlab.android.nfc.CardMaintenance
import java.util.concurrent.atomic.AtomicReference

class NfcSession : ViewModel() {
    var mode by mutableStateOf("")
    val awaitingDestination get() = mode == "sourceRead"
    val readerPaused get() = awaitingDestination || verified || inspection != null || maintenanceOffer != null || offer != null || retryRequired
    var title by mutableStateOf("")
    var method = ""
    var status by mutableStateOf("")
    var busy by mutableStateOf(false)
    var retryRequired by mutableStateOf(false)
    var verified by mutableStateOf(false)
    internal var inspection by mutableStateOf<ScannedContent?>(null)
    var lookingUpContent by mutableStateOf(false)
    var count by mutableStateOf(0)
    var playlistId: String? = null
    var payload: ByteArray? = null
    var donorTagId: ByteArray? = null
    var offer by mutableStateOf<CardWrite.Permission?>(null)
    var overwrite: CardWrite.Permission? = null
    var maintenanceOffer by mutableStateOf<CardMaintenance.Permission?>(null)
    var maintenancePermission: CardMaintenance.Permission? = null
    val maintenanceRecovery = AtomicReference<CardMaintenance.Permission?>()
    val recovery = AtomicReference<CardWrite.Permission?>()
    val written = mutableSetOf<String>()
    var history by mutableStateOf(emptyList<WriteEntry>())
}
