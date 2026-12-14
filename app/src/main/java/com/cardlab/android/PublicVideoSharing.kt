package com.cardlab.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private fun sharePreferences(context: Context) =
    context.getSharedPreferences("public_video_sharing", Context.MODE_PRIVATE)

internal fun preferredVideoRecipient(context: Context): String? =
    sharePreferences(context).getString("recipient", null)

internal fun shareVideo(context: Context, intent: Intent, target: String?): Boolean {
    if (target != null) {
        val opened = runCatching { context.startActivity(Intent(intent).setPackage(target)) }.isSuccess
        if (opened) return true
        val prefs = sharePreferences(context)
        if (prefs.getString("recipient", null) == target) prefs.edit().remove("recipient").apply()
    }
    return runCatching { context.startActivity(Intent.createChooser(intent, "Share public video link")) }.isSuccess
}

@Composable
internal fun PublicVideoShareDialog(url: String, onDismiss: () -> Unit, onShare: (String?) -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { sharePreferences(context) }
    val apps = remember(context) {
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_SEND).setType("text/plain"),
            PackageManager.MATCH_DEFAULT_ONLY).mapNotNull { info ->
            val activity = info.activityInfo ?: return@mapNotNull null
            if (activity.packageName == context.packageName || !activity.exported) null
            else activity.packageName to info.loadLabel(context.packageManager).toString()
        }.distinctBy { it.first }.sortedBy { it.second }
    }
    val remembered = prefs.getString("recipient", null)
    var selected by remember { mutableStateOf(apps.firstOrNull { it.first == remembered }?.first) }
    var rememberChoice by remember { mutableStateOf(selected != null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Share public video link") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text(url)
                apps.forEach { (packageName, name) ->
                    TextButton(onClick = { selected = packageName }) {
                        Text(if (selected == packageName) "$name · selected" else name)
                    }
                }
                if (apps.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = rememberChoice, onCheckedChange = { rememberChoice = it })
                    Text("Remember this app")
                }
                TextButton(onClick = { onShare(null) }) { Text("Use Android share sheet") }
                if (remembered != null) TextButton(onClick = {
                    prefs.edit().remove("recipient").apply(); selected = null; rememberChoice = false
                }) { Text("Forget preferred app") }
            }
        },
        confirmButton = { TextButton(enabled = selected != null, onClick = {
            if (rememberChoice) prefs.edit().putString("recipient", selected).apply()
            else if (selected == remembered) prefs.edit().remove("recipient").apply()
            onShare(selected)
        }) { Text("Share") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
