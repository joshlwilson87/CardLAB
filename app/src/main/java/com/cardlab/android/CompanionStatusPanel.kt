package com.cardlab.android

import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch

/** Explicit user-initiated status check only. Never acquires audio or opens another app. */
@Composable
internal fun CompanionStatusPanel() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val pins = remember {
        BuildConfig.COMPANION_SIGNER_SHA256.split(",").filter { it.isNotEmpty() }.toSet()
    }
    var checking by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Not checked.") }
    Text("CardLAB Audio Engine")
    if (pins.isEmpty()) {
        Text("Companion verification is not configured for this build.")
    } else {
        Text(status)
        OutlinedButton(enabled = !checking, onClick = {
            checking = true
            status = "Checking authenticated companion…"
            scope.launch {
                try {
                    status = when (CompanionStatusProbe.query(context, pins)) {
                        true -> "Authenticated companion; acquisition is not enabled in this CardLAB build."
                        false -> "Authenticated companion; status-only mode."
                        null -> "No trusted, compatible companion response. Check installation and try again."
                    }
                } finally {
                    checking = false
                }
            }
        }) { Text(if (checking) "Checking…" else "Check Audio Engine") }
    }
}
