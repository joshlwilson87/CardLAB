package com.cardlab.android

import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class YotoSignedIdentityTest {
    private val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val now = 1_800_000_000L
    private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    private val keys = (key.public as RSAPublicKey).let {
        JSONObject().put("keys", JSONArray().put(JSONObject().put("kid", "signing-test").put("kty", "RSA")
            .put("alg", "RS256").put("n", encode(it.modulus.toByteArray()))
            .put("e", encode(it.publicExponent.toByteArray())))).toString()
    }
    private fun claims(audience: String = YotoIdentity.CLIENT) = JSONObject()
        .put("iss", YotoIdentity.ISSUER).put("aud", audience).put("sub", "auth0|synthetic-user")
        .put("iat", now - 10).put("exp", now + 1000).put("nonce", "synthetic-transaction")
    private fun sign(claims: JSONObject): String {
        val header = """{"alg":"RS256","kid":"signing-test"}"""
        val data = encode(header.toByteArray()) + "." + encode(claims.toString().toByteArray())
        val signature = Signature.getInstance("SHA256withRSA").apply { initSign(key.private); update(data.toByteArray()) }
        return data + "." + encode(signature.sign())
    }

    @Test fun preservesExistingSubjectKeyAndVerifiesAccessTokenBinding() {
        val source = "synthetic-api-token"
        val hash = MessageDigest.getInstance("SHA-256").digest(source.toByteArray()).copyOf(16)
        val signed = sign(claims().put("at_hash", encode(hash)))
        val verified = YotoIdentity.verify(signed, keys, "synthetic-transaction", source, now)
        assertEquals(YotoClient.processingSubjectKey("""{"sub":"auth0|synthetic-user"}"""), verified)
        assertTrue(runCatching { YotoIdentity.verify(signed, keys, "synthetic-transaction", "swapped-token", now) }.isFailure)
        assertTrue(runCatching { YotoIdentity.verify(signed, keys, "wrong-nonce", source, now) }.isFailure)
    }

    @Test fun rejectsWrongIssuerAudienceExpiredAndTamperedTokens() {
        fun assertRejected(token: String) {
            assertTrue(runCatching { YotoIdentity.verify(token, keys, "synthetic-transaction", "access", now) }.isFailure)
        }
        assertRejected(sign(claims("another-client")))
        assertRejected(sign(claims().put("exp", now - 61)))
        assertRejected(sign(claims().put("iss", "https://elsewhere.example/")))
        val good = sign(claims()).split('.')
        assertRejected(good[0] + "." + encode(claims().put("sub", "attacker").toString().toByteArray()) + "." + good[2])
    }

    @Test fun fallbackRequiresSignedApiAudienceClientAndManagementGrant() {
        val api = claims(YotoIdentity.API).put("azp", YotoIdentity.CLIENT).put("scope", "user:content:manage")
        assertEquals(YotoIdentity.subjectKey("auth0|synthetic-user"), YotoIdentity.verifyApiToken(sign(api), keys, now))
        val wrongAudience = sign(api.put("aud", "https://different.example"))
        assertTrue(runCatching { YotoIdentity.verifyApiToken(wrongAudience, keys, now) }.exceptionOrNull() is YotoAudienceRejected)
        val readOnly = sign(api.put("aud", YotoIdentity.API).put("scope", "user:content:view"))
        assertTrue(runCatching { YotoIdentity.verifyApiToken(readOnly, keys, now) }.isFailure)
        val wrongClient = sign(api.put("scope", "user:content:manage").put("azp", "different-client"))
        assertTrue(runCatching { YotoIdentity.verifyApiToken(wrongClient, keys, now) }.isFailure)
    }
}
