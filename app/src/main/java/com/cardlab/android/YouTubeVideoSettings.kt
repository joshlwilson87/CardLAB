package com.cardlab.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun YouTubeVideoSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showing by remember { mutableStateOf(false) }
    var configured by remember { mutableStateOf(YouTubeVideoLinks.hasKey(context)) }
    var key by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var sharedStatus by remember { mutableStateOf("Not checked") }
    LaunchedEffect(showing) {
        if (showing) {
            sharedStatus = "Checking…"
            sharedStatus = withContext(Dispatchers.IO) { sharedYouTubeStatus(context) }
        }
    }
    var working by remember { mutableStateOf(false) }
    fun close() {
        if (!working) {
            showing = false
            key = ""
            status = null
        }
    }

    OutlinedButton(onClick = { showing = true }) {
        Text(if (configured) "YouTube API key configured" else "YouTube video search settings")
    }
    if (!showing) return
    AlertDialog(onDismissRequest = ::close, title = { Text("YouTube video search") },
        text = {
            Column {
                Text("Shared metadata: $sharedStatus")
                Text(if (configured) "Your personal key overrides shared metadata." else "CardLAB automatically uses shared metadata when enabled for this device.")
                Text("Optional personal key: enable YouTube Data API v3 in Google Cloud and restrict the key to that API.")
                OutlinedTextField(key, { key = it.take(128); status = null }, enabled = !working,
                    label = { Text(if (configured) "Replacement API key" else "API key") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                status?.let { Text(it) }
                TextButton(enabled = !working && (configured || key.isNotBlank()), onClick = {
                    working = true
                    scope.launch {
                        try {
                            status = withContext(Dispatchers.IO) { YouTubeVideoLinks.test(context, key.trim()) }.label
                        } finally { working = false }
                    }
                }) { Text("Test connection") }
                if (configured) TextButton(enabled = !working, onClick = {
                    if (runCatching { YouTubeVideoLinks.clearKey(context) }.isSuccess) {
                        configured = false
                        status = "API key removed"
                    } else status = "Could not remove the stored API key"
                }) { Text("Remove key") }
            }
        },
        confirmButton = { TextButton(enabled = key.isNotBlank() && !working, onClick = {
            val result = runCatching { YouTubeVideoLinks.saveKey(context, key.trim()) }
            if (result.isSuccess) {
                configured = true
                close()
            } else status = "Check the API key format and try again."
        }) { Text("Save key") } },
        dismissButton = { TextButton(enabled = !working, onClick = ::close) { Text("Close") } })
}

internal suspend fun sharedYouTubeStatus(context: android.content.Context): String {
    val settings = runCatching { StudioCanvaConnection(context).load() }.getOrNull()
        ?: return "Connect your CardLAB gateway first"
    return try {
        if (CanvaGateway(settings.endpoint, { settings.session }).sharedMetadataEnabled()) "Available" else "Not enabled"
    } catch (error: CanvaGatewayError) {
        when (error.code) {
            401 -> "Reconnect your CardLAB gateway"
            403, 404 -> "Not enabled for this device"
            else -> "Temporarily unavailable"
        }
    } catch (_: java.io.IOException) {
        "Temporarily unavailable"
    } catch (_: org.json.JSONException) {
        "Temporarily unavailable"
    }
}
