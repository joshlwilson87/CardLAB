package com.cardlab.android

import android.content.Context
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Separate explicit approval namespace, including in persisted jobs. */
internal fun permittedAudioStorageKey(reference: String): String? = when {
    reference.matches(Regex("approved-audio:[0-9a-f]{64}")) -> reference.substringAfter(':')
    reference.matches(Regex("companion-audio:[0-9a-f]{64}")) -> "companion:" + reference.substringAfter(':')
    else -> null
}
internal fun isCompanionReference(reference: String): Boolean =
    reference.startsWith("companion-audio:") && permittedAudioStorageKey(reference) != null

/** Mirror the companion's narrow direct-file policy. */
internal fun companionSourceFor(url: HttpUrl): String? {
    if (!publicDownloadUrl(url) || url.query != null || url.toString().length > 4096) return null
    return when {
        url.host == "upload.wikimedia.org" && url.encodedPath.startsWith("/wikipedia/") -> "commons"
        (url.host == "archive.org" || url.host.endsWith(".archive.org")) &&
            (url.encodedPath.startsWith("/download/") || url.encodedPath.startsWith("/items/")) -> "archive"
        url.host == "upload.wikimedia.org" || url.host == "archive.org" || url.host.endsWith(".archive.org") -> null
        isDirectCompanionFile(url) -> "direct"
        else -> null
    }
}

private fun isDirectCompanionFile(url: HttpUrl): Boolean {
    val host = url.host
    if (!host.contains('.') || host.endsWith('.') || host.contains(':') ||
        host.all { it.isDigit() || it == '.' } ||
        listOf(".local", ".localhost", ".internal", ".home.arpa").any(host::endsWith)) return false
    return url.encodedPath.substringAfterLast('/').substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) in
        setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac")
}

internal fun configuredCompanionSigners(): Set<String> =
    BuildConfig.COMPANION_SIGNER_SHA256.split(",").filter { it.isNotEmpty() }.toSet()

internal class CompanionApprovedAcquisition(
    private val context: Context,
    private val registry: PermittedAudioStore,
    private val account: StateFlow<String?>,
) : AudioAcquisitionProvider {
    override fun supports(source: AudioCandidate): Boolean =
        source.origin == AudioOrigin.AUTHORIZED_DOWNLOAD && isCompanionReference(source.reference)

    override suspend fun acquire(source: AudioCandidate, destination: File, progress: (Long, Long?) -> Unit) {
        error("Companion downloads require the original job account.")
    }

    override suspend fun acquireForAccount(accountKey: String, source: AudioCandidate, destination: File,
                                           progress: (Long, Long?) -> Unit) {
        fun checkAccount() {
            if (account.value != accountKey) throw RecordingUnavailable()
        }
        checkAccount()
        require(supports(source))
        val pins = configuredCompanionSigners()
        if (pins.isEmpty()) throw RecordingUnavailable()
        val url = withContext(Dispatchers.IO) { registry.resolve(accountKey, source.reference) }
        checkAccount()
        val parsed = url?.toHttpUrlOrNull() ?: throw RecordingUnavailable()
        val provider = companionSourceFor(parsed) ?: throw RecordingUnavailable()
        try {
            CompanionAudioClient.acquire(context, pins, provider, parsed.toString(), destination,
                checkActive = ::checkAccount, progress = progress)
            if (account.value != accountKey) {
                destination.delete()
                throw RecordingUnavailable()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: CompanionSourceFailure) {
            throw failure
        } catch (unavailable: RecordingUnavailable) {
            throw unavailable
        } catch (_: Exception) {
            throw RecordingDownloadFailed()
        }
    }
}
