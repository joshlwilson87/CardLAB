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

internal fun publicDownloadUrl(url: HttpUrl): Boolean =
    url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
        url.fragment == null && !url.host.endsWith(".local") && !url.host.endsWith(".localhost") &&
        url.host != "localhost"

internal fun isPublicAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress) return false
    val bytes = address.address.map { it.toInt() and 255 }
    if (bytes.size == 16) return bytes[0] in 0x20..0x3f && !(bytes[0] == 0x20 && bytes[1] == 1 && bytes[2] == 0x0d && bytes[3] == 0xb8)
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

    @Synchronized fun register(account: String, urls: List<String>): List<String> {
        val store = storage(account)
        val entries = JSONObject(store.load() ?: "{}")
        val refs = urls.map { raw ->
            val url = requireNotNull(raw.toHttpUrlOrNull()?.takeIf(::publicDownloadUrl)) { "Use a public HTTPS audio link." }
            require(url.toString().length <= 4_096)
            val id = opaqueAudioId(url.toString())
            entries.put(id, url.toString())
            "approved-audio:$id"
        }
        check(entries.length() <= 2_048) { "The permitted audio catalog is full." }
        store.save(entries.toString())
        return refs
    }

    @Synchronized fun resolve(account: String, reference: String): String? {
        if (!reference.matches(Regex("approved-audio:[0-9a-f]{64}"))) return null
        return JSONObject(storage(account).load() ?: "{}").opt(reference.removePrefix("approved-audio:")) as? String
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
        val key = requireNotNull(account.value)
        val url = withContext(Dispatchers.IO) { registry.resolve(key, source.reference) }
        if (account.value != key || url == null) throw RecordingUnavailable()
        val acquisition = DirectAudioAcquisition(
            AudioDownloadPolicy { recordingDownloadAllowed(source.provenance, it) }, http = client)
        try {
            acquisition.acquire(source.copy(reference = url), destination, progress)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (unavailable: RecordingUnavailable) {
            throw unavailable
        } catch (_: Exception) {
            throw RecordingDownloadFailed()
        }
    }
}
