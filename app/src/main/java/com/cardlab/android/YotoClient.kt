package com.cardlab.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.openid.appauth.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class Playlist(val id: String, val title: String, val artwork: String?, val seconds: Long?)
data class Library(val playlists: List<Playlist> = emptyList(), val cached: Boolean = false)

class YotoClient(context: Context, private val clearArtwork: () -> Unit) {
    private val store = SessionStore(context)
    private val cache = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val service = AuthorizationService(context)
    private val mutex = Mutex()
    private val identityMutex = Mutex()
    private val http = OkHttpClient.Builder().callTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private var state = runCatching { store.load()?.let(AuthState::jsonDeserialize) }.getOrNull() ?: AuthState()
    private var account = 0L
    private var revision = 0L
    private val connection = MutableStateFlow(state.isAuthorized)
    val connected = connection.asStateFlow()
    private val processingIdentity = MutableStateFlow<String?>(null)
    val processingAccount = processingIdentity.asStateFlow()
    private val libraryState = MutableStateFlow(
        if (connection.value) Library(readCache(), cached = cache.contains("playlists")) else Library()
    )
    val library = libraryState.asStateFlow()

    private val config = AuthorizationServiceConfiguration(
        Uri.parse("https://login.yotoplay.com/authorize"), Uri.parse("https://login.yotoplay.com/oauth/token")
    )

    fun loginIntent(manageContent: Boolean = false): Intent = service.getAuthorizationRequestIntent(
        AuthorizationRequest.Builder(
            config, "tpc_rNBuBa68cRbenUmRwZJmmP", ResponseTypeValues.CODE,
            Uri.parse("com.cardlab.android://callback")
        )
            .setScope(if (manageContent) YotoAuthorization.MANAGE_REQUEST else YotoAuthorization.LIBRARY_REQUEST)
            .setAdditionalParameters(mapOf("audience" to "https://api.yotoplay.com"))
            .apply { if (manageContent) setPrompt("consent") }
            .build()
    )

    suspend fun finishLogin(intent: Intent) = mutex.withLock {
        val response = AuthorizationResponse.fromIntent(intent)
            ?: error("Yoto sign-in was cancelled or rejected.")
        withContext(NonCancellable) {
            val token = requestToken(response.createTokenExchangeRequest())
            val next = AuthState(response, null).apply { update(token, null) }
            check(!next.refreshToken.isNullOrEmpty()) { "Yoto did not grant persistent sign-in." }
            withContext(Dispatchers.IO) {
                clearLibrary()
                store.save(next.jsonSerializeString())
            }
            processingIdentity.value = null
            state = next
            account++
            connection.value = true
            libraryState.value = Library()
        }
    }

    private suspend fun requestToken(request: TokenRequest): TokenResponse =
        suspendCancellableCoroutine { continuation ->
            service.performTokenRequest(request) { result, error ->
                if (result != null) continuation.resume(result)
                else continuation.resumeWithException(error ?: IOException("Empty Yoto token response."))
            }
        }

    private data class Access(val token: String, val account: Long, val revision: Long)

    private suspend fun access(rejected: Access? = null, expectedAccount: Long? = null): Access = mutex.withLock {
        check(expectedAccount == null || account == expectedAccount) { "Yoto account changed." }
        check(connection.value && (rejected == null || account == rejected.account)) { "Reconnect Yoto to continue." }
        val current = state.accessToken
        if (current != null && !state.needsTokenRefresh && revision != rejected?.revision) {
            return@withLock Access(current, account, revision)
        }
        // A rotating refresh must finish and be persisted even if the caller leaves the screen.
        withContext(NonCancellable) {
            val response = try {
                requestToken(state.createTokenRefreshRequest())
            } catch (error: AuthorizationException) {
                val invalid = AuthorizationException.TokenRequestErrors.INVALID_GRANT
                if (error.type == invalid.type && error.code == invalid.code) {
                    clearSession()
                    throw YotoAccessException("Yoto session expired. Reconnect to continue.")
                }
                throw IOException("Could not refresh the Yoto session.", error)
            }
            state.update(response, null)
            if (!canManageContent()) processingIdentity.value = null
            try {
                check(!state.accessToken.isNullOrEmpty() && !state.refreshToken.isNullOrEmpty())
                withContext(Dispatchers.IO) { store.save(state.jsonSerializeString()) }
            } catch (error: Exception) {
                clearSession()
                throw IllegalStateException("Could not save your Yoto session. Reconnect to continue.", error)
            }
            Access(checkNotNull(state.accessToken), account, ++revision)
        }
    }

    /** Session-bound token supplier. Never substitutes credentials from a later login.
     * Persistent account identity must be established separately before queue restoration. */
    internal suspend fun managementTokenSupplier(expectedKey: String): suspend () -> String {
        val epoch = mutex.withLock {
            check(processingIdentity.value == expectedKey)
            check(connection.value && canManageContent()) {
                "Reconnect Yoto with content management permission."
            }
            account
        }
        return {
            val credential = access(expectedAccount = epoch)
            mutex.withLock {
                check(account == epoch && processingIdentity.value == expectedKey && connection.value &&
                    canManageContent()) {
                    "Yoto management session changed."
                }
                credential.token
            }
        }
    }

    private fun canManageContent() = YotoAuthorization.canManage(state.scope)

    private fun requireManagementGrant() {
        if (!connection.value) throw YotoAccessException("Connect to Yoto to continue.")
        if (!canManageContent()) throw YotoAccessException(
            "Yoto did not grant playlist management. Authorize Yoto and allow Make Your Own content changes."
        )
    }

    /** Use the authenticated OpenID UserInfo subject from Yoto's published issuer. */
    suspend fun resolveProcessingAccount(): String = identityMutex.withLock {
        val epoch = mutex.withLock { account }
        try {
            mutex.withLock { requireManagementGrant() }
            var credential = access(expectedAccount = epoch)
            var result = fetchIdentity(credential)
            if (result.first == 401) {
                credential = access(credential, expectedAccount = epoch)
                result = fetchIdentity(credential)
            }
            when (result.first) {
                200 -> Unit
                401 -> throw YotoAccessException("Yoto rejected the session after refresh. Reconnect and try again.")
                403 -> throw YotoAccessException("Yoto granted playlist management but refused account identity access. Reauthorize Yoto.")
                429, in 500..599 -> throw YotoAccessException("Yoto account verification is temporarily unavailable. Try again later.")
                else -> throw YotoAccessException("Yoto account verification failed (HTTP ${result.first}).")
            }
            val key = try {
                processingSubjectKey(result.second)
            } catch (_: Exception) {
                throw YotoAccessException("Yoto returned an invalid account identity. Your saved jobs remain locked.")
            }
            mutex.withLock {
                check(account == epoch)
                requireManagementGrant()
                processingIdentity.value = key
                key
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            mutex.withLock { if (account == epoch) processingIdentity.value = null }
            throw error
        }
    }

    private suspend fun fetchIdentity(access: Access): Pair<Int, String> = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("${IDENTITY_ISSUER}userinfo")
            .header("Authorization", "Bearer ${access.token}").build()
        http.newCall(request).execute().use { response ->
            val body = if (response.isSuccessful) requireNotNull(response.body).source().let {
                check(!it.request(65_537)) { "Yoto identity response is too large." }
                it.readUtf8()
            } else ""
            response.code to body
        }
    }

    private suspend fun fetch(access: Access): Pair<Int, String> = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("https://api.yotoplay.com/content/mine")
            .header("Authorization", "Bearer ${access.token}").build()
        http.newCall(request).execute().use { it.code to if (it.isSuccessful) it.body?.string().orEmpty() else "" }
    }

    internal suspend fun scannedMetadata(id: String): YotoCardMetadata? {
        if (!id.matches(Regex("[A-Za-z0-9]{1,46}")) || !connection.value) return null
        suspend fun lookup(credential: Access) = withContext(Dispatchers.IO) {
            val request = Request.Builder().url("https://api.yotoplay.com/content/$id")
                .header("Authorization", "Bearer ${credential.token}").build()
            http.newCall(request).execute().use { response ->
                val source = response.body?.source()
                val metadata = if (response.isSuccessful && source != null && !source.request(512_001)) {
                    parseScannedMetadata(source.readUtf8(), id)
                } else null
                response.code to metadata
            }
        }
        var credential = access()
        var result = lookup(credential)
        if (result.first == 401) {
            credential = access(credential, expectedAccount = credential.account)
            result = lookup(credential)
        }
        return mutex.withLock { result.second.takeIf { account == credential.account && connection.value } }
    }

    suspend fun refreshLibrary() {
        try {
            var credential = access()
            var result = fetch(credential)
            if (result.first == 401) {
                credential = access(credential)
                result = fetch(credential)
            }
            when (result.first) {
                200 -> Unit
                401 -> error("Yoto rejected this session. Sign out and reconnect.")
                403 -> error("Yoto did not grant access to your MYO playlists.")
                in 500..599, 429 -> throw IOException("Yoto is temporarily unavailable.")
                else -> error("Yoto could not load your playlists (${result.first}).")
            }
            val playlists = withContext(Dispatchers.IO) { parseLibrary(result.second) }
            mutex.withLock {
                if (credential.account == account) {
                    libraryState.value = Library(playlists)
                    cache.edit().putString("playlists", encode(playlists)).apply()
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: IOException) {
            mutex.withLock {
                if (connection.value && cache.contains("playlists")) {
                    libraryState.value = Library(readCache(), cached = true)
                    return
                }
            }
            throw IllegalStateException("Yoto is unavailable. Check your connection and try again.", error)
        } catch (error: org.json.JSONException) {
            throw IllegalStateException("Yoto returned an unreadable playlist response.", error)
        }
    }

    suspend fun logout() = mutex.withLock { withContext(NonCancellable) { clearSession() } }

    private suspend fun clearSession() {
        processingIdentity.value = null
        state = AuthState()
        account++
        connection.value = false
        libraryState.value = Library()
        withContext(Dispatchers.IO) {
            try {
                store.clear()
            } finally {
                clearLibrary()
            }
        }
    }

    private fun clearLibrary() {
        check(cache.edit().clear().commit()) { "Could not clear saved playlists." }
        clearArtwork()
    }

    private fun readCache(): List<Playlist> = runCatching {
        val rows = JSONArray(cache.getString("playlists", "[]"))
        (0 until rows.length()).map { i ->
            val row = rows.getJSONObject(i)
            Playlist(row.getString("id"), row.getString("title"), row.opt("artwork") as? String,
                (row.opt("seconds") as? Number)?.toLong())
        }
    }.getOrDefault(emptyList())

    private fun encode(playlists: List<Playlist>) = JSONArray().apply {
        playlists.forEach {
            put(JSONObject().put("id", it.id).put("title", it.title)
                .put("artwork", it.artwork).put("seconds", it.seconds))
        }
    }.toString()

    companion object {
        private const val IDENTITY_ISSUER = "https://login.yotoplay.com/"

        internal fun processingSubjectKey(body: String): String {
            val subject = JSONObject(body).opt("sub") as? String
            require(subject != null && subject.length in 1..255 &&
                subject.all { it.code in 33..126 }) { "Yoto did not return a valid account subject." }
            val bytes = java.security.MessageDigest.getInstance("SHA-256")
                .digest(("oidc:" + IDENTITY_ISSUER + subject).toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
        }

        internal fun parseLibrary(body: String): List<Playlist> {
            val cards = JSONObject(body).getJSONArray("cards")
            return (0 until cards.length()).mapNotNull { index ->
                val card = cards.getJSONObject(index)
                if (card.optBoolean("deleted")) return@mapNotNull null
                val id = card.getString("cardId")
                check(id.isNotBlank()) { "Yoto returned a playlist without an ID." }
                val metadata = card.optJSONObject("metadata")
                val artwork = sequenceOf(metadata, card.optJSONObject("content"))
                    .mapNotNull { it?.optJSONObject("cover")?.opt("imageL") as? String }
                    .mapNotNull { it.toHttpUrlOrNull()?.takeIf { url -> url.isHttps }?.toString() }
                    .firstOrNull()
                val duration = (metadata?.optJSONObject("media")?.opt("duration") as? Number)
                    ?.toDouble()?.takeIf { it.isFinite() && it >= 0 }?.toLong()
                Playlist(id, (card.opt("title") as? String)?.takeIf(String::isNotBlank) ?: "Untitled", artwork, duration)
            }.distinctBy(Playlist::id)
        }
    }
}
