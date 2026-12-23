package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.auth.Identity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64

/** Ephemeral fixtures only. No credentials or provider requests are involved. */
class IdentityTest {
    private val encode = Base64.getUrlEncoder().withoutPadding()
    private val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val publicKey = pair.public as RSAPublicKey
    private val key = JSONObject().put("kid","local").put("kty","RSA")
        .put("n", encode.encodeToString(publicKey.modulus.toByteArray()))
        .put("e", encode.encodeToString(publicKey.publicExponent.toByteArray()))
    private val keys = JSONObject().put("keys", JSONArray().put(key))
    private fun token(): String {
        val header = JSONObject().put("alg","RS256").put("kid","local")
        val claims = JSONObject().put("iss","https://auth.openai.com").put("aud","app")
            .put("iat",95L).put("exp",200L).put("sub","test-user").put("nonce","unique")
        val input = listOf(header,claims).joinToString(".") { encode.encodeToString(it.toString().toByteArray()) }
        val sig = Signature.getInstance("SHA256withRSA")
        sig.initSign(pair.private)
        sig.update(input.toByteArray())
        return input+"."+encode.encodeToString(sig.sign())
    }

    @Test fun checksSessionAndExpiration() {
        val signed = token()
        assertEquals("test-user",Identity.subject(signed,keys,"app","unique",100))
        assertThrows(IllegalArgumentException::class.java) { Identity.subject(signed,keys,"another","unique",100) }
        assertThrows(IllegalArgumentException::class.java) { Identity.subject(signed,keys,"app","old",100) }
        assertThrows(IllegalArgumentException::class.java) { Identity.subject(signed,keys,"app","unique",200) }
    }
}
