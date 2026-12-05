package com.cardlab.android

import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

internal object YotoIdentity {
    const val ISSUER = "https://login.yotoplay.com/"
    const val CLIENT = "tpc_rNBuBa68cRbenUmRwZJmmP"
    const val API = "https://api.yotoplay.com"

    fun subjectKey(subject: String): String {
        require(subject.length in 1..255 && subject.all { it.code in 33..126 })
        return MessageDigest.getInstance("SHA-256").digest(("oidc:" + ISSUER + subject).toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun signedClaims(jws: String, keys: String, now: Long): JSONObject {
        require(jws.length <= 32_768)
        val token = jws.split('.')
        require(token.size == 3 && token.all { it.isNotEmpty() && it.all { c -> c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-_" } })
        fun decode(value: String) = Base64.getUrlDecoder().decode(value)
        val header = JSONObject(String(decode(token[0]), Charsets.UTF_8))
        val alg = header.getString("alg")
        require(alg == "RS256" || alg == "PS256")
        require(!header.has("crit"))
        val kid = header.getString("kid")
        require(kid.isNotBlank())
        val published = JSONObject(keys).getJSONArray("keys")
        val jwk = (0 until published.length()).map { published.getJSONObject(it) }.single {
            it.optString("kid") == kid && it.optString("kty") == "RSA" &&
                it.optString("use", "sig") == "sig" && it.optString("alg", alg) == alg
        }
        val modulus = BigInteger(1, decode(jwk.getString("n")))
        require(modulus.bitLength() in 2048..8192)
        val key = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(modulus, BigInteger(1, decode(jwk.getString("e")))))
        val signature = Signature.getInstance(if (alg == "RS256") "SHA256withRSA" else "RSASSA-PSS")
        signature.initVerify(key)
        if (alg == "PS256") signature.setParameter(PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1))
        signature.update((token[0] + "." + token[1]).toByteArray(Charsets.US_ASCII))
        require(signature.verify(decode(token[2])))

        val claims = JSONObject(String(decode(token[1]), Charsets.UTF_8))
        require(claims.getString("iss") == ISSUER)
        require(claims.getLong("exp") > now - 60 && claims.getLong("iat") <= now + 60)
        if (claims.has("nbf")) require(claims.getLong("nbf") <= now + 60)
        return claims
    }

    private fun audiences(claims: JSONObject): List<String> = when (val audience = claims.get("aud")) {
            is String -> listOf(audience)
            is JSONArray -> (0 until audience.length()).map { audience.getString(it) }
            else -> emptyList()
        }
    fun verify(idToken: String, keys: String, nonce: String, accessToken: String, now: Long): String {
        val claims = signedClaims(idToken, keys, now)
        val audience = audiences(claims)
        require(CLIENT in audience)
        if (audience.size > 1 || claims.has("azp")) require(claims.getString("azp") == CLIENT)
        require(nonce.isNotEmpty() && claims.getString("nonce") == nonce)
        if (claims.has("at_hash")) {
            fun decode(value: String) = Base64.getUrlDecoder().decode(value)
            val digest = MessageDigest.getInstance("SHA-256").digest(accessToken.toByteArray(Charsets.US_ASCII)).copyOf(16)
            require(MessageDigest.isEqual(digest, decode(claims.getString("at_hash"))))
        }
        return subjectKey(claims.getString("sub"))
    }

    /** Auth0 JWT access-token profile. Only use the token returned by the same PKCE code exchange. */
    fun verifyApiToken(token: String, keys: String, now: Long): String {
        val claims = signedClaims(token, keys, now)
        if (API !in audiences(claims)) throw YotoAudienceRejected()
        val authorizedClient = listOf("azp", "client_id").filter(claims::has).map(claims::getString)
        require(authorizedClient.isNotEmpty() && authorizedClient.all { it == CLIENT })
        require(YotoAuthorization.canManage(claims.getString("scope")))
        return subjectKey(claims.getString("sub"))
    }

}

internal class YotoAudienceRejected : IllegalArgumentException("Yoto API token audience mismatch")
