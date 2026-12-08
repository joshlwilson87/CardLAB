package com.cardlab.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContracts

/** Remember a provider's document location, not a guessed filesystem path. */
internal class AudioImportLocation(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("audio_import_location", Context.MODE_PRIVATE)
    fun remember(uri: Uri?) {
        if (uri?.scheme == "content" && uri.authority != null) {
            prefs.edit().putString("last_document", uri.toString()).apply()
        }
    }
    fun applyTo(intent: Intent): Intent {
        val uri = prefs.getString("last_document", null)?.let(Uri::parse)
        if (uri?.scheme == "content") intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, uri)
        return intent
    }
}

internal class RememberedAudioDocument(private val location: AudioImportLocation) :
    ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        location.applyTo(super.createIntent(context, input))
}

internal class RememberedAudioDocuments(private val location: AudioImportLocation) :
    ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        location.applyTo(super.createIntent(context, input))
}
