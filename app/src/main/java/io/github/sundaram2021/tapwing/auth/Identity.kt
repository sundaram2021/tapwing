package io.github.sundaram2021.tapwing.auth

import org.json.JSONObject
import java.math.BigInteger
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/** Verify against the issuer's fixed HTTPS JWKS. Never follow a key URL supplied by a token. */
object Identity {
    private val decoder = Base64.getUrlDecoder()
    fun subject(token: String, keys: JSONObject, client: String, nonce: String, now: Long): String {
        require(token.length <= 65536)
        val pieces = token.split('.')
        require(pieces.size == 3)
        val header = JSONObject(String(decoder.decode(pieces[0]), Charsets.UTF_8))
        require(header.getString("alg") == "RS256" && !header.has("crit"))
        val kid = header.getString("kid")
        val jwks = keys.getJSONArray("keys")
        val key = (0 until jwks.length()).map { jwks.getJSONObject(it) }.single {
            it.optString("kid") == kid && it.optString("kty") == "RSA" &&
                it.optString("use", "sig") == "sig" && it.optString("alg", "RS256") == "RS256"
        }
        val spec = RSAPublicKeySpec(BigInteger(1, decoder.decode(key.getString("n"))),
            BigInteger(1, decoder.decode(key.getString("e"))))
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(KeyFactory.getInstance("RSA").generatePublic(spec))
        verifier.update((pieces[0] + "." + pieces[1]).toByteArray(Charsets.US_ASCII))
        require(verifier.verify(decoder.decode(pieces[2])))
        val payload = JSONObject(String(decoder.decode(pieces[1]), Charsets.UTF_8))
        require(payload.getString("iss") == "https://auth.openai.com")
        val aud = payload.optJSONArray("aud")
        require(if (aud == null) payload.getString("aud") == client
            else (0 until aud.length()).any { aud.getString(it) == client } &&
                    (aud.length() == 1 || payload.getString("azp") == client))
        require(payload.optString("azp", client) == client && payload.getLong("exp") > now)
        require(payload.optLong("nbf", 0) <= now + 60 && payload.getLong("iat") <= now + 60)
        require(payload.getString("nonce") == nonce)
        return payload.getString("sub").also { require(it.isNotBlank()) }
    }
}
