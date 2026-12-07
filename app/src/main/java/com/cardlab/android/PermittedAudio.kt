package com.cardlab.android

import android.content.Context
import java.io.File
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.json.JSONObject

internal fun publicDownloadUrl(url: HttpUrl): Boolean {
    val host = url.host.trimEnd('.')
    if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() ||
        url.password.isNotEmpty() || url.fragment != null || host == "localhost" ||
        host.endsWith(".local") || host.endsWith(".localhost") || host.isBlank()) return false
    // Reject non-public IP literals even if the HTTP implementation skips DNS for literals.
    if (host.contains(':') || host.all { it.isDigit() || it == '.' }) {
        return runCatching { isPublicAddress(InetAddress.getByName(host)) }.getOrDefault(false)
    }
    return true
}

internal fun isPublicAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress) return false
    val bytes = address.address.map { it.toInt() and 255 }
    if (bytes.size == 16) {
        val (a, b, c, d) = bytes
        return a in 0x20..0x3f &&
            !(a == 0x20 && b == 0x01 && c < 0x02) && // special-purpose /23
            !(a == 0x20 && b == 0x01 && c == 0x0d && d == 0xb8) &&
            !(a == 0x20 && b == 0x02) && // 6to4 transition
            !(a == 0x3f && b == 0xff && c < 0x10) // documentation /20
    }
    val (a, b, c) = bytes
    return a in 1..223 && !(a == 100 && b in 64..127) && !(a == 192 && b == 0 && c in listOf(0, 2)) &&
        !(a == 198 && b in 18..19) && !(a == 198 && b == 51 && c == 100) && !(a == 203 && b == 0 && c == 113)
}

internal fun publicDownloadClient(): OkHttpClient = OkHttpClient.Builder()
    .proxy(Proxy.NO_PROXY)
    .dns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            Dns.SYSTEM.lookup(hostname).also { addresses ->
                if (addresses.isEmpty() || addresses.any { !isPublicAddress(it) }) {
                    throw UnknownHostException("Destination is outside the public network.")
                }
            }
    })
    .followRedirects(false).followSslRedirects(false)
    .connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
    .callTimeout(15, TimeUnit.MINUTES).build()

internal fun opaqueAudioId(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }

/** Jobs and drafts hold opaque references. Private enclosure URLs live in the encrypted account store. */
internal class PermittedAudioStore(private val context: Context) {
    private fun storage(account: String): SessionStore {
        require(account.matches(Regex("[0-9a-f]{64}")))
        return SessionStore(context, "permitted_audio_$account")
    }

    @Synchronized fun register(account: String, urls: List<String>, companion: Boolean = false): List<String> {
        val store = storage(account)
        val entries = JSONObject(store.load() ?: "{}")
        val refs = urls.map { raw ->
            val url = requireNotNull(raw.toHttpUrlOrNull()?.takeIf(::publicDownloadUrl)) { "Use a public HTTPS audio link." }
            require(url.toString().length <= 4_096)
            val id = opaqueAudioId(url.toString())
            if (companion) {
                require(companionSourceFor(url) != null) { "Unsupported Audio Engine source." }
                entries.put("companion:$id", url.toString())
                "companion-audio:$id"
            } else {
                entries.put(id, url.toString())
                "approved-audio:$id"
            }
        }
        check(entries.length() <= 2_048) { "The permitted audio catalog is full." }
        store.save(entries.toString())
        return refs
    }

    @Synchronized fun resolve(account: String, reference: String): String? {
        val key = permittedAudioStorageKey(reference) ?: return null
        return JSONObject(storage(account).load() ?: "{}").opt(key) as? String
    }
}

internal class ApprovedAudioAcquisition(
    private val registry: PermittedAudioStore,
    private val account: StateFlow<String?>
) : AudioAcquisitionProvider {
    private val client = publicDownloadClient()
    override fun supports(source: AudioCandidate) = source.origin == AudioOrigin.AUTHORIZED_DOWNLOAD &&
        source.reference.startsWith("approved-audio:")

    override suspend fun acquire(source: AudioCandidate, destination: File, progress: (Long, Long?) -> Unit) {
        error("Approved downloads require the original job account.")
    }

    override suspend fun acquireForAccount(accountKey: String, source: AudioCandidate, destination: File,
                                           progress: (Long, Long?) -> Unit) {
        if (account.value != accountKey) throw RecordingUnavailable()
        val url = withContext(Dispatchers.IO) { registry.resolve(accountKey, source.reference) }
        if (account.value != accountKey || url == null) throw RecordingUnavailable()
        val acquisition = DirectAudioAcquisition(
            AudioDownloadPolicy { account.value == accountKey && recordingDownloadAllowed(source.provenance, it) }, http = client)
        try {
            acquisition.acquire(source.copy(reference = url), destination) { bytes, total ->
                if (account.value != accountKey) throw RecordingUnavailable()
                progress(bytes, total)
            }
            if (account.value != accountKey) {
                destination.delete()
                throw RecordingUnavailable()
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (unavailable: RecordingUnavailable) {
            throw unavailable
        } catch (_: Exception) {
            throw RecordingDownloadFailed()
        }
    }
}
