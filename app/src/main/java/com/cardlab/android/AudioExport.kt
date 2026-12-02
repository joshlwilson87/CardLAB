package com.cardlab.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/** Export a prepared recording before temporary job cleanup.
 * The caller must keep the source alive until export finishes.
 */
class AudioExport(context: Context) {
    private val resolver = context.applicationContext.contentResolver

    fun createDocumentIntent(title: String, mimeType: String): Intent {
        require(mimeType.startsWith("audio/"))
        require(title.isNotBlank())
        return Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType
            putExtra(Intent.EXTRA_TITLE, title)
        }
    }

    suspend fun export(source: File, destination: Uri,
                       progress: (Long, Long) -> Unit = { _, _ -> }): Long =
        withContext(Dispatchers.IO) {
            require(destination.scheme == "content")
            require(source.isFile && source.length() > 0)
            val total = source.length()
            var copied = 0L
            source.inputStream().use { input ->
                requireNotNull(resolver.openOutputStream(destination, "w")).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        copied += count
                        progress(copied, total)
                    }
                    output.flush()
                    check(copied == total) { "Source changed during export." }
                }
            }
            copied
        }
}
