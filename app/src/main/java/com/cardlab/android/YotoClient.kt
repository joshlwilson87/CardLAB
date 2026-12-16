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

data class Playlist(val id: String, val title: String, val artwork: String?, val seconds: Long?,
    val podcast: Boolean = false, val updatedAt: Long? = null)
data class Library(val playlists: List<Playlist> = emptyList(), val cached: Boolean = false)

class YotoClient(context: Context, private val clearArtwork: () -> Unit) {
    private val store = SessionStore(context)
    private val cache = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val service = AuthorizationService(context)
    private val mutex = Mutex()
    private val identityMutex = Mutex()
    private val http = OkHttpClient.Builder().callTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private var state = AuthState()
    private var verifiedAccount: String? = null

    init {
        runCatching {
            val saved = JSONObject(store.load() ?: "{}")
            val auth = saved.optJSONObject("oauth") ?: saved
            state = AuthState.jsonDeserialize(auth)
            verifiedAccount = saved.optString("verifiedAccount").takeIf { it.matches(Regex("[a-f0-9]{64}")) }
        }
    }

    private var identityIssue = "Reauthorize Yoto once to verify your account with the updated sign-in."
    private fun persist(auth: AuthState, key: String?) = store.save(JSONObject()
        .put("oauth", auth.jsonSerialize())
        .put("verifiedAccount", key).toString())
    private var account = 0L
    private var revision = 0L
    private val loginEvents = MutableStateFlow(0)
    internal val loginChanges = loginEvents.asStateFlow()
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
            config, YotoIdentity.CLIENT, ResponseTypeValues.CODE,
            Uri.parse("com.cardlab.android://callback")
        )
            .setScope(if (manageContent) YotoAuthorization.MANAGE_REQUEST else YotoAuthorization.LIBRARY_REQUEST)
            .setAdditionalParameters(mapOf("audience" to YotoIdentity.API))
            .apply { if (manageContent) setPrompt("consent") }
            .build()
    )

    suspend fun finishLogin(intent: Intent) = mutex.withLock {
        val response = AuthorizationResponse.fromIntent(intent)
            ?: error("Yoto sign-in was cancelled or rejected.")
        withContext(NonCancellable) {
            val token = try {
                requestToken(response.createTokenExchangeRequest())
            } catch (error: AuthorizationException) {
                if (error.type == AuthorizationException.TYPE_GENERAL_ERROR &&
                    error.code == AuthorizationException.GeneralErrors.NETWORK_ERROR.code) {
                    throw YotoAccessException("Yoto sign-in could not reach the token service. Check your connection.")
                }
                throw YotoAccessException("Yoto rejected the authorization exchange. Start a fresh sign-in.")
            }
            val next = AuthState(response, null).apply { update(token, null) }
            check(!next.refreshToken.isNullOrEmpty()) { "Yoto did not grant persistent sign-in." }
            var issue = "Reauthorize Yoto from Create a playlist to verify your account."
            val key = if (YotoAuthorization.canManage(next.scope)) {
                try {
                    withContext(Dispatchers.IO) {
                        val request = Request.Builder().url(YotoIdentity.ISSUER + ".well-known/jwks.json").build()
                        http.newCall(request).execute().use {
                            if (!it.isSuccessful) throw IOException("Signing keys unavailable")
                            val source = requireNotNull(it.body).source()
                            check(!source.request(65_537))
                            val keys = source.readUtf8()
                            val now = System.currentTimeMillis() / 1000
                            val apiToken = requireNotNull(token.accessToken)
                            val idKey = token.idToken?.let { signed ->
                                runCatching { YotoIdentity.verify(signed, keys,
                                    requireNotNull(response.request.nonce), apiToken, now) }.getOrNull()
                            }
                            val apiKey = try {
                                YotoIdentity.verifyApiToken(apiToken, keys, now)
                            } catch (audience: YotoAudienceRejected) {
                                throw audience
                            } catch (_: Exception) { null }
                            if (idKey != null && apiKey != null) check(idKey == apiKey)
                            idKey ?: apiKey
                        }
                    }.also {
                        if (it == null) issue = if (token.idToken == null)
                            "Yoto did not return an OpenID identity token or a verifiable account-bearing API token."
                        else "Neither Yoto token met signature, issuer, client, timing and account verification requirements."
                    }
                } catch (_: YotoAudienceRejected) {
                    issue = "The signed Yoto API token targets a different audience. CardLAB requested https://api.yotoplay.com."
                    null
                } catch (_: IOException) {
                    issue = "Yoto identity signing keys were unavailable. Check connectivity and reauthorize."
                    null
                } catch (_: Exception) {
                    issue = "The Yoto identity token failed signature, issuer, application audience or sign-in validation. Reauthorize Yoto."
                    null
                }
            } else null
            withContext(Dispatchers.IO) {
                clearLibrary()
                persist(next, key)
            }
            verifiedAccount = key
            identityIssue = issue
            processingIdentity.value = null
            state = next
            account++
            connection.value = true
            loginEvents.value++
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
                withContext(Dispatchers.IO) { persist(state, verifiedAccount) }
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

    internal val hasRememberedPlaylistAccount: Boolean
        get() = verifiedAccount != null && canManageContent()

    private fun canManageContent() = YotoAuthorization.canManage(state.scope)

    private fun requireManagementGrant() {
        if (!connection.value) throw YotoAccessException("Connect to Yoto to continue.")
        if (!canManageContent()) throw YotoAccessException(
            "Yoto did not grant playlist management. Authorize Yoto and allow Make Your Own content changes."
        )
    }

    /** Bind the verified code-exchange identity and refreshed API session to the same account epoch. */
    suspend fun resolveProcessingAccount(): String = identityMutex.withLock {
        val (epoch, key) = mutex.withLock {
            requireManagementGrant()
            account to (verifiedAccount ?: throw YotoAccessException(identityIssue))
        }
        try {
            var credential = access(expectedAccount = epoch)
            var result = fetch(credential)
            if (result.first == 401) {
                credential = access(credential, expectedAccount = epoch)
                result = fetch(credential)
            }
            when (result.first) {
                200 -> if (runCatching { JSONObject(result.second).optJSONArray("cards") }.getOrNull() == null)
                    throw YotoAccessException("Yoto API returned an invalid library response.")
                401 -> throw YotoAccessException(if (result.audienceRejected)
                    "Yoto API explicitly rejected the token audience. CardLAB requested https://api.yotoplay.com."
                    else "Yoto API rejected the token after refresh (HTTP 401). Account identity was verified.")
                403 -> throw YotoAccessException("Yoto API refused access (HTTP 403) despite the reported management grant.")
                429, in 500..599 -> throw YotoAccessException("Yoto API is temporarily unavailable. Try again later.")
                else -> throw YotoAccessException("Yoto API verification failed (HTTP ${result.first}).")
            }
            mutex.withLock {
                check(account == epoch && verifiedAccount == key)
                requireManagementGrant()
                processingIdentity.value = key
                key
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            mutex.withLock { if (account == epoch) processingIdentity.value = null }
            throw error
        }
    }

    private data class LibraryResponse(val first: Int, val second: String, val audienceRejected: Boolean)

    private suspend fun fetch(access: Access): LibraryResponse = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("${YotoIdentity.API}/content/mine")
            .header("Authorization", "Bearer ${access.token}").build()
        http.newCall(request).execute().use { response ->
            val body = if (response.isSuccessful) requireNotNull(response.body).source().let {
                check(!it.request(8_388_609)) { "Yoto library response is too large." }
                it.readUtf8()
            } else ""
            val challenge = response.header("WWW-Authenticate").orEmpty()
            LibraryResponse(response.code, body, challenge.contains("audience", ignoreCase = true))
        }
    }

    internal suspend fun scannedMetadata(id: String, includeTracklist: Boolean = false): YotoCardMetadata? {
        if (!id.matches(Regex("[A-Za-z0-9]{1,46}")) || !connection.value) return null
        suspend fun lookup(credential: Access) = withContext(Dispatchers.IO) {
            val request = Request.Builder().url("https://api.yotoplay.com/content/$id")
                .header("Authorization", "Bearer ${credential.token}").build()
            http.newCall(request).execute().use { response ->
                val source = response.body?.source()
                val limit = if (includeTracklist) 8_388_609L else 512_001L
                val metadata = if (response.isSuccessful && source != null && !source.request(limit)) {
                    parseScannedMetadata(source.readUtf8(), id, includeTracklist)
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
        verifiedAccount = null
        identityIssue = "Reauthorize Yoto to verify your account."
        account++
        connection.value = false
        loginEvents.value++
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
                (row.opt("seconds") as? Number)?.toLong(), row.optBoolean("podcast"),
                (row.opt("updatedAt") as? Number)?.toLong())
        }
    }.getOrDefault(emptyList())

    private fun encode(playlists: List<Playlist>) = JSONArray().apply {
        playlists.forEach {
            put(JSONObject().put("id", it.id).put("title", it.title)
                .put("artwork", it.artwork).put("seconds", it.seconds)
                .put("podcast", it.podcast).put("updatedAt", it.updatedAt))
        }
    }.toString()

    companion object {
        internal fun processingSubjectKey(body: String): String {
            val subject = JSONObject(body).opt("sub") as? String
            return YotoIdentity.subjectKey(requireNotNull(subject) { "Invalid account identity" })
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
                val podcast = metadata?.optString("category")?.equals("podcast", ignoreCase = true) == true ||
                    !(metadata?.opt("feedUrl") as? String).isNullOrBlank()
                val updated = runCatching { java.time.Instant.parse(card.optString("updatedAt")).toEpochMilli() }.getOrNull()
                Playlist(id, (card.opt("title") as? String)?.takeIf(String::isNotBlank) ?: "Untitled", artwork, duration, podcast, updated)
            }.distinctBy(Playlist::id)
        }
    }
}
