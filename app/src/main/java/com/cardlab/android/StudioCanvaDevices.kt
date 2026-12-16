package com.cardlab.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
internal fun StudioCanvaDevices(
    gateway: CanvaGateway,
    onClose: () -> Unit,
    onDisconnected: (String) -> Unit
) {
    var devices by remember { mutableStateOf<List<CanvaGateway.Device>>(emptyList()) }
    var revoke by remember { mutableStateOf<CanvaGateway.Device?>(null) }
    var delete by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    suspend fun change(action: suspend () -> Unit) {
        busy = true
        message = ""
        try { action() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { message = "Could not complete this account action. Check your connection and retry." }
        finally { busy = false }
    }
    LaunchedEffect(gateway) { change { devices = gateway.devices() } }

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Canva account") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message.isNotEmpty()) Text(message)
                if (!busy && devices.isEmpty()) TextButton(onClick = { scope.launch { change { devices = gateway.devices() } } }) {
                    Text("Retry")
                }
                val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
                devices.sortedByDescending { it.current }.forEach { device ->
                    Text(if (device.current) "This device" else "Device linked " + dateFormat.format(Date(device.createdAt)))
                    OutlinedButton(enabled = !busy, onClick = { revoke = device }) {
                        Text(if (device.current) "Sign out" else "Revoke device")
                    }
                }
                TextButton(enabled = !busy, onClick = { delete = true }) { Text("Delete gateway account") }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Done") } }
    )

    revoke?.let { device ->
        AlertDialog(onDismissRequest = { revoke = null },
            title = { Text(if (device.current) "Sign out of Canva here?" else "Revoke this device?") },
            text = { Text("This ends the selected device's gateway session.") },
            confirmButton = {
                TextButton(onClick = {
                    revoke = null
                    scope.launch {
                        change {
                            if (gateway.revokeDevice(device.id)) onDisconnected("Signed out of Canva on this device.")
                            else devices = gateway.devices()
                        }
                    }
                }) { Text(if (device.current) "Sign out" else "Revoke") }
            },
            dismissButton = { TextButton(onClick = { revoke = null }) { Text("Cancel") } }
        )
    }

    if (delete) AlertDialog(onDismissRequest = { delete = false },
        title = { Text("Delete Canva gateway account?") },
        text = { Text("This removes gateway links and signs out all devices. Studio artwork stays on this phone and your designs stay in Canva.") },
        confirmButton = {
            TextButton(onClick = {
                delete = false
                scope.launch {
                    change {
                        val revoked = gateway.deleteAccount()
                        onDisconnected(if (revoked) "Gateway account deleted."
                            else "Gateway account deleted. Remove CardLAB access in your Canva settings.")
                    }
                }
            }) { Text("Delete account") }
        },
        dismissButton = { TextButton(onClick = { delete = false }) { Text("Cancel") } }
    )
}
