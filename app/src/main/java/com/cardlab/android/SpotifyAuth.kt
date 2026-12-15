package com.cardlab.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import net.openid.appauth.*
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Use one instance per application session. Call on the main thread. */
class SpotifyAuth(context: Context, redirectUri: String = "com.cardlab.android://callback", accountKey: String? = null) : AutoCloseable {
    companion object {
        const val CLIENT_ID = "7573e3ce8318495786eab24e54230616"
    }
    private val service = AuthorizationService(context.applicationContext)
    private val store = SpotifyStateStore(context.applicationContext, accountKey)
    private val redirect = Uri.parse(redirectUri)
    private var state = store.load()
    private var generation = 0
    private var pendingState: String? = null
    private var closed = false
    private val config = AuthorizationServiceConfiguration(
        Uri.parse("https://accounts.spotify.com/authorize"),
        Uri.parse("https://accounts.spotify.com/api/token")
    )
    val connected: Boolean get() = state.isAuthorized
    fun authorizationIntent(switchAccount: Boolean = false): Intent {
        check(!closed)
        generation++
        val request = AuthorizationRequest.Builder(config, CLIENT_ID, ResponseTypeValues.CODE, redirect)
            .setScope("playlist-read-private playlist-read-collaborative")
            .apply { if (switchAccount) setAdditionalParameters(mapOf("show_dialog" to "true")) }
            .build() // AppAuth generates state and S256 PKCE verifier.
        pendingState = requireNotNull(request.state)
        return service.getAuthorizationRequestIntent(request)
    }
    fun complete(data: Intent?, done: (Result<Unit>) -> Unit) {
        val expected = pendingState
        pendingState = null
        val response = data?.let { AuthorizationResponse.fromIntent(it) }
        if (closed || expected == null || response == null || response.state != expected || response.request.state != expected || response.request.clientId != CLIENT_ID ||
            response.request.redirectUri != redirect || response.request.codeVerifier == null) {
            done(Result.failure(IllegalStateException("Spotify authorization cancelled or invalid")))
            return
        }
        val attempt = ++generation
        val next = AuthState(response, null)
        service.performTokenRequest(response.createTokenExchangeRequest(), NoClientAuthentication.INSTANCE) { token, error ->
            if (attempt != generation) {
                done(Result.failure(IllegalStateException("Spotify session changed")))
            } else if (token == null || error != null) {
                done(Result.failure(IllegalStateException("Spotify token exchange failed")))
            } else {
                done(runCatching { next.update(token, null); store.save(next); state = next })
            }
        }
    }
    fun accessToken(forceRefresh: Boolean = false, done: (Result<String>) -> Unit) {
        if (closed || !connected) { done(Result.failure(IllegalStateException("Connect Spotify first"))); return }
        val current = state
        val attempt = generation
        if (forceRefresh) current.setNeedsTokenRefresh(true)
        current.performActionWithFreshTokens(service, NoClientAuthentication.INSTANCE) { token, _, error ->
            if (attempt != generation || current !== state) {
                done(Result.failure(IllegalStateException("Spotify session changed")))
            } else if (error != null || token == null) {
                done(Result.failure(IllegalStateException("Spotify authorization needs attention")))
            } else {
                done(runCatching { store.save(current); token })
            }
        }
    }
    fun disconnect() { generation++; pendingState = null; state = AuthState(); store.clear() }
    override fun close() { if (!closed) { closed = true; generation++; pendingState = null; service.dispose() } }
}

private class SpotifyStateStore(context: Context, accountKey: String?) {
    private val suffix = accountKey?.also { require(it.matches(Regex("[a-f0-9]{64}"))) }?.let { "_$it" }.orEmpty()
    private val prefs = context.getSharedPreferences("spotify_auth_encrypted$suffix", Context.MODE_PRIVATE)
    private val alias = "cardlab.spotify.auth.v1$suffix"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (ks.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        ).apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    fun save(state: AuthState) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.iv + cipher.doFinal(state.jsonSerializeString().toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString("state", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit())
    }
    fun load(): AuthState = try {
        val value = prefs.getString("state", null)
        if (value == null) AuthState() else {
            val bytes = Base64.decode(value, Base64.NO_WRAP)
            require(bytes.size > 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            AuthState.jsonDeserialize(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
        }
    } catch (_: Exception) { clear(); AuthState() }
    fun clear() { check(prefs.edit().clear().commit()) }
}
