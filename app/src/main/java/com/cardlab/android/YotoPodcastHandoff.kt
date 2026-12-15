package com.cardlab.android

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val YOTO_CREATE = "https://yotoplay.com/create"

internal fun podcastHandoffFeed(input: String): String? {
    val original = input.trim()
    val url = original.takeIf { it.length <= 4096 }?.toHttpUrlOrNull() ?: return null
    return original.takeIf {
        publicDownloadUrl(url) &&
            url.host != "spotify.com" && !url.host.endsWith(".spotify.com")
    }
}

@Composable
internal fun YotoPodcastHandoff(feedUrl: String = "") {
    val context = LocalContext.current
    val browser = LocalUriHandler.current
    var open by remember { mutableStateOf(false) }
    Button(onClick = { open = true }) { Text("Create a live podcast in Yoto") }
    if (!open) return
    var feed by remember(feedUrl) { mutableStateOf(feedUrl) }
    var error by remember { mutableStateOf(false) }
    val rss = podcastHandoffFeed(feed)
    fun launch(copy: Boolean) {
        error = runCatching {
            if (copy) {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                requireNotNull(clipboard).setPrimaryClip(ClipData.newPlainText("Podcast RSS", requireNotNull(rss)))
            }
            browser.openUri(YOTO_CREATE)
        }.isFailure
        if (!error) open = false
    }
    AlertDialog(onDismissRequest = { open = false }, title = { Text("Create a live podcast") },
        text = {
            Column {
                Text("In Yoto Make Your Own, sign in, choose Podcasts and add the show's public RSS feed. Yoto manages episode updates for podcasts created there.")
                OutlinedTextField(feed, { feed = it.take(4096) }, label = { Text("Public RSS URL (optional)") },
                    singleLine = true, isError = feed.isNotBlank() && rss == null)
                if (feed.isNotBlank() && rss == null) Text("Use the publisher’s public HTTPS RSS URL.")
                if (error) Text("Could not open Yoto Make Your Own.")
            }
        },
        confirmButton = {
            TextButton(onClick = { launch(rss != null) }, enabled = feed.isBlank() || rss != null) {
                Text(if (rss == null) "Open Yoto" else "Copy RSS and open Yoto")
            }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } })
}
