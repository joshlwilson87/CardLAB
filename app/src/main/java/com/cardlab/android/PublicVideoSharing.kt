package com.cardlab.android

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import java.util.UUID

private const val RECIPIENT = "recipient"
private const val CHOSEN = "com.cardlab.android.PUBLIC_SHARE_TARGET_CHOSEN"

private fun sharePreferences(context: Context) =
    context.getSharedPreferences("public_video_sharing", Context.MODE_PRIVATE)

private data class ShareRecipient(val component: ComponentName, val label: String, val icon: Drawable?)

private fun resolveRecipient(context: Context, component: ComponentName): ShareRecipient {
    val pm = context.packageManager
    val activity = runCatching { pm.getActivityInfo(component, 0) }.getOrNull()
    val app = activity?.applicationInfo ?: runCatching { pm.getApplicationInfo(component.packageName, 0) }.getOrNull()
    val label = app?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: component.packageName
    return ShareRecipient(component, label, app?.loadIcon(pm))
}

private fun recipients(context: Context): List<ShareRecipient> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
    return pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).mapNotNull { info ->
        val activity = info.activityInfo ?: return@mapNotNull null
        if (activity.packageName == context.packageName || !activity.exported || !activity.enabled ||
            !activity.applicationInfo.enabled || (!activity.permission.isNullOrEmpty() &&
                context.checkSelfPermission(activity.permission) != PackageManager.PERMISSION_GRANTED)) return@mapNotNull null
        val recipient = resolveRecipient(context, ComponentName(activity.packageName, activity.name))
        recipient.copy(label = info.loadLabel(pm).toString().ifBlank { recipient.label })
    }.distinctBy(ShareRecipient::component).sortedBy { it.label.lowercase() }
}

internal fun preferredVideoRecipient(context: Context): String? =
    sharePreferences(context).getString(RECIPIENT, null)

private val sealPackages = listOf("com.sanshiro.sealex", "com.junkfood.seal")

internal fun sealLaunchPackages(preferredRecipient: String?): List<String> {
    val preferred = preferredRecipient?.substringBefore('/')?.takeIf { it in sealPackages }
    return (listOfNotNull(preferred) + sealPackages).distinct()
}

/** Launch the app itself, not its share activity; never resubmit the recording link. */
internal fun openSealApp(context: Context): Boolean {
    val preferred = preferredVideoRecipient(context)
    val selected = recipients(context).firstOrNull { it.component.flattenToString() == preferred }
    val packages = if (selected != null) listOf(selected.component.packageName)
        else sealLaunchPackages(preferred)
    return packages.any { packageName ->
        runCatching {
            val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return@runCatching false
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }
}

@Composable
private fun currentRecipient(): String? {
    val context = LocalContext.current
    val prefs = remember(context) { sharePreferences(context) }
    var target by remember(prefs) { mutableStateOf(preferredVideoRecipient(context)) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == RECIPIENT) target = preferredVideoRecipient(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return target
}

internal fun shareVideo(context: Context, intent: Intent, target: String?, rememberNative: Boolean = false,
                        onDirectLaunch: (String) -> Unit = {}): Boolean {
    if (target != null) {
        val component = ComponentName.unflattenFromString(target)
        val direct = Intent(intent).apply {
            if (component != null) setComponent(component) else setPackage(target)
        }
        if (runCatching { context.startActivity(direct) }.isSuccess) {
            onDirectLaunch(component?.packageName ?: target)
            return true
        }
        if (preferredVideoRecipient(context) == target) sharePreferences(context).edit().remove(RECIPIENT).apply()
    }
    val callback = if (rememberNative) PendingIntent.getBroadcast(context, 0,
        Intent(context, PublicShareTargetReceiver::class.java).setAction(CHOSEN)
            .setData(Uri.fromParts("cardlab-share", UUID.randomUUID().toString(), null)),
        PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_MUTABLE).intentSender else null
    return runCatching {
        context.startActivity(Intent.createChooser(intent, "Share public video link", callback))
    }.isSuccess
}

class PublicShareTargetReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != CHOSEN) return
        val component = intent.getParcelableExtra<ComponentName>(Intent.EXTRA_CHOSEN_COMPONENT) ?: return
        if (component.packageName == context.packageName || component.packageName == "android") return
        // The callback comes from the system chooser after an explicit opt-in and selection.
        sharePreferences(context).edit().putString(RECIPIENT, component.flattenToString()).apply()
    }
}

@Composable
private fun RecipientIcon(icon: Drawable?) {
    if (icon == null) return
    val bitmap = remember(icon) { icon.toBitmap(48, 48).asImageBitmap() }
    Image(bitmap, contentDescription = null, modifier = Modifier.size(24.dp).padding(end = 4.dp))
}

@Composable
internal fun ShareVideoButton(enabled: Boolean, onShare: (String?) -> Unit) {
    val context = LocalContext.current
    val target = currentRecipient()
    val recipient = remember(context, target) {
        target?.let { ComponentName.unflattenFromString(it) ?: ComponentName(it, "") }
            ?.let { resolveRecipient(context, it) }
    }
    TextButton(onClick = { onShare(target) }, enabled = enabled) {
        RecipientIcon(recipient?.icon)
        Text(recipient?.let { if (it.component.packageName in sealPackages) "Download with Seal" else "Share via ${it.label}" } ?: "Share link")
    }
}

@Composable
internal fun PublicVideoShareDialog(url: String?, onDismiss: () -> Unit, onShare: (String?, Boolean) -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { sharePreferences(context) }
    val apps = remember(context) { recipients(context) }
    val remembered = currentRecipient()
    var selected by remember { mutableStateOf(apps.firstOrNull { it.component.flattenToString() == remembered }) }
    var rememberChoice by remember { mutableStateOf(remembered != null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (url == null) "Preferred sharing app" else "Share public video link") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                if (url != null) Text(url)
                apps.forEach { app ->
                    TextButton(onClick = { selected = app }) {
                        RecipientIcon(app.icon)
                        Text(if (selected == app) "${app.label} · selected" else app.label)
                    }
                }
                if (url != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = rememberChoice, onCheckedChange = { rememberChoice = it })
                        Text("Remember the app I select")
                    }
                    TextButton(onClick = { onShare(null, rememberChoice) }) { Text("Use Android share sheet") }
                } else if (apps.isEmpty()) {
                    Text("You can remember an app from the Android share sheet when sharing a video link.")
                }
                if (remembered != null) TextButton(onClick = {
                    prefs.edit().remove(RECIPIENT).apply()
                    selected = null
                    rememberChoice = false
                }) { Text("Reset preferred app") }
            }
        },
        confirmButton = { TextButton(enabled = selected != null, onClick = {
            val target = selected?.component?.flattenToString() ?: return@TextButton
            if (url == null || rememberChoice) prefs.edit().putString(RECIPIENT, target).apply()
            if (url == null) onDismiss() else onShare(target, false)
        }) { Text(if (url == null) "Save" else "Share") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
internal fun PublicVideoShareSettings() {
    var showing by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val target = currentRecipient()
    val label = remember(context, target) {
        target?.let { ComponentName.unflattenFromString(it) ?: ComponentName(it, "") }
            ?.let { resolveRecipient(context, it).label }
    }
    OutlinedButton(onClick = { showing = true }) { Text(label?.let { "Sharing app · $it" } ?: "Preferred sharing app") }
    if (showing) PublicVideoShareDialog(null, { showing = false }) { _, _ -> }
}

@Composable
internal fun SealSetupSettings(owner: PlaylistAccountSession?) {
    val context = LocalContext.current
    val browser = androidx.compose.ui.platform.LocalUriHandler.current
    var showing by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var problem by remember { mutableStateOf(false) }
    val compatible = { recipients(context).filter { it.component.packageName in sealPackages } }
    var seal by remember(context) { mutableStateOf(compatible()) }
    val target = currentRecipient()
    DisposableEffect(context) {
        val lifecycle = (context as? androidx.lifecycle.LifecycleOwner)?.lifecycle
        val listener = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) seal = compatible()
        }
        lifecycle?.addObserver(listener)
        onDispose { lifecycle?.removeObserver(listener) }
    }
    OutlinedButton(onClick = { seal = compatible(); showing = true }) {
        Text("External audio app setup")
    }
    if (showing) AlertDialog(
        onDismissRequest = { showing = false },
        title = { Text("External audio app setup") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Choose an installed app to receive authorised public recording links. Compatibility does not establish that an app is trustworthy.")
                val apps = recipients(context)
                val ordered = (seal + apps).distinctBy(ShareRecipient::component)
                ordered.forEach { recipient ->
                    val selected = target == recipient.component.flattenToString()
                    OutlinedButton(enabled = !selected, onClick = {
                        sharePreferences(context).edit().putString(RECIPIENT, recipient.component.flattenToString()).apply()
                    }) { Text(if (selected) "${recipient.label} selected" else "Use ${recipient.label}") }
                }
                TextButton(onClick = {
                    problem = runCatching {
                        browser.openUri("https://github.com/San-Shiro/SealEx/releases")
                    }.isFailure
                }) { Text("SealEx official releases") }
                if (problem) Text("Could not open the release page.")
                TextButton(onClick = { seal = compatible() }) { Text("Refresh installed apps") }
                Text("Choose a dedicated download folder in your audio app and grant CardLAB access to the same folder.")
                if (owner != null) AudioFolderSettings(owner)
                else Text("Connect Yoto with playlist access to choose an audio folder.")
                Text("Test with an authorised recording, then return and refresh the audio folder.")
            }
        },
        confirmButton = { TextButton(onClick = { showing = false }) { Text("Done") } }
    )
}
