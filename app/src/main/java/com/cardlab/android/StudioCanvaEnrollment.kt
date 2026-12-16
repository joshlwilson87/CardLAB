package com.cardlab.android

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.MessageDigest

internal data class StudioCanvaEnrollmentState(val id: String, val proof: String, val expires: Long) {
    fun encode(): String = JSONObject().put("id", id).put("proof", proof).put("expires", expires).toString()

    companion object {
        fun decode(value: String): StudioCanvaEnrollmentState = JSONObject(value).let {
            StudioCanvaEnrollmentState(it.getString("id"), it.getString("proof"), it.getLong("expires"))
        }

        fun challenge(proof: String): String = MessageDigest.getInstance("SHA-256")
            .digest(proof.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}

@Composable
internal fun StudioCanvaEnrollment(
    connection: StudioCanvaConnection,
    reauthorize: Boolean,
    onConnected: (StudioCanvaConnection.Settings) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gateway = remember { CanvaGateway(BuildConfig.CANVA_GATEWAY, { "" }) }
    var enabled by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<StudioCanvaEnrollmentState?>(null) }
    var templates by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        try {
            enabled = gateway.enrollmentEnabled()
            if (enabled) pending = withContext(Dispatchers.IO) {
                connection.enrollmentCheckpoint.load()?.let(StudioCanvaEnrollmentState::decode)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Manual and operator connections are available offline. */ }
    }

    LaunchedEffect(pending, retry) {
        val attempt = pending ?: return@LaunchedEffect
        try {
            while (attempt.expires > System.currentTimeMillis()) {
                if (gateway.claimEnrollment(attempt)) {
                    val profile = StudioCanvaConnection.Settings(BuildConfig.CANVA_GATEWAY, attempt.proof, publicAccount = true)
                    withContext(Dispatchers.IO) {
                        connection.returnCheckpoint.clear()
                        connection.save(profile)
                        connection.enrollmentCheckpoint.clear()
                    }
                    onConnected(profile)
                    return@LaunchedEffect
                }
                delay(5000)
            }
            withContext(Dispatchers.IO) { connection.enrollmentCheckpoint.clear() }
            pending = null
            message = "Canva sign-in expired. Connect again."
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: CanvaGatewayError) {
            message = when (error.reason) {
                "device_limit" -> "Use a connected device to remove an old session, then retry."
                else -> "Could not confirm Canva sign-in. Retry or use manual import."
            }
        } catch (_: Exception) {
            message = "Canva sign-in is waiting for a connection. Retry when online."
        }
    }

    if (!enabled) return
    if (pending != null) {
        Text(message.ifEmpty { "Finish signing in to Canva, then return to CardLAB." })
        if (message.isNotEmpty()) TextButton(onClick = { message = ""; retry++ }) { Text("Retry connection") }
        TextButton(onClick = {
            pending = null
            scope.launch {
                try { withContext(Dispatchers.IO) { connection.enrollmentCheckpoint.clear() } }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { message = "Could not clear the saved sign-in." }
            }
        }) { Text("Cancel sign-in") }
        return
    }

    Column {
        FilterChip(selected = templates, enabled = !starting, onClick = { templates = !templates },
            label = { Text("Request Brand Templates") })
        Button(enabled = !starting, onClick = {
            starting = true
            message = ""
            scope.launch {
                try {
                    val proof = canvaNonce()
                    val result = gateway.startEnrollment(StudioCanvaEnrollmentState.challenge(proof), templates)
                    val attempt = StudioCanvaEnrollmentState(result.id, proof, System.currentTimeMillis() + 600_000)
                    withContext(Dispatchers.IO) { connection.enrollmentCheckpoint.save(attempt.encode()) }
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(result.url)))
                    pending = attempt
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { message = "Could not start Canva sign-in. You can still use manual PNG import." }
                finally { starting = false }
            }
        }) { Text(if (reauthorize) "Reconnect Canva" else "Connect Canva") }
        if (message.isNotEmpty()) Text(message)
    }
}
