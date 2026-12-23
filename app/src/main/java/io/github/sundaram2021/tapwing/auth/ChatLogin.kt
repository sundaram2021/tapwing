package io.github.sundaram2021.tapwing.auth

import io.github.sundaram2021.tapwing.cloud.ConnectionIssue
import io.github.sundaram2021.tapwing.cloud.Transport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** OpenAI's dynamic client flow for locally run clients. No shared credential or web relay. */
class ChatLogin(private val store: Vault, private val network: Transport) {
    private val random = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private fun secret() = encoder.encodeToString(ByteArray(32).also { random.nextBytes(it) })
    private fun now() = System.currentTimeMillis() / 1000
    private val resource = "https://api.openai.com/v1"
    private val auth = "https://auth.openai.com"

    suspend fun connect(openBrowser: (String) -> Unit) = withContext(Dispatchers.IO) {
        val saved = store.registration()
        val returning = saved.optString("client")
        val state = secret()
        val nonce = secret()
        val verifier = secret()
        val challenge = encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val (callback, redirect) = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
            val uri = "http://127.0.0.1:${server.localPort}/auth/callback"
            val url = "$auth/api/accounts/authorize".toHttpUrl().newBuilder()
                .addQueryParameter("client_id", returning.ifBlank { "dynamic_agent_client" })
                .apply { if (returning.isBlank()) addQueryParameter("agent_name_hint", "Tapwing") }
                .addQueryParameter("ext_agent_host_id", saved.getString("host"))
                .addQueryParameter("response_type", "code")
                .addQueryParameter("resource", resource)
                .addQueryParameter("redirect_uri", uri)
                .addQueryParameter("scope", "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct")
                .addQueryParameter("nonce", nonce).addQueryParameter("state", state)
                .addQueryParameter("code_challenge_method", "S256").addQueryParameter("code_challenge", challenge)
                .build()
            withContext(Dispatchers.Main) { openBrowser(url.toString()) }
            withTimeout(180000) { accept(server, state) } to uri
        }
        if (callback.queryParameter("error") != null) throw ConnectionIssue("Sign-in canceled or permission declined.")
        val issued = callback.queryParameter("client_id") ?: returning
        require(issued.isNotBlank() && issued != "dynamic_agent_client")
        require(returning.isBlank() || returning == issued)
        val response = token(FormBody.Builder()
            .add("grant_type", "authorization_code").add("code", requireNotNull(callback.queryParameter("code")))
            .add("code_verifier", verifier).add("redirect_uri", redirect), issued)
        val keys = network.json(Request.Builder().url("$auth/.well-known/jwks.json").build())
        val subject = Identity.subject(response.getString("id_token"), keys, issued, nonce, now())
        require(!saved.has("sub") || subject == saved.getString("sub"))
        val record = JSONObject().put("host", saved.getString("host")).put("client", issued).put("sub", subject)
        val granted = response.getString("scope")
        if ("chatgpt.tokens.use.direct" !in granted.split(' ')) {
            throw ConnectionIssue("Plan permission wasn’t granted. Local commands remain available.")
        }
        currentCoroutineContext().ensureActive()
        store.saveIfCurrent(saved, updated(record, response))
    }

    private suspend fun accept(server: ServerSocket, state: String): HttpUrl {
        server.soTimeout = 350
        while (true) {
            currentCoroutineContext().ensureActive()
            val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
            socket.use {
                it.soTimeout = 1200
                val input = it.getInputStream().buffered()
                val line = StringBuilder()
                try {
                    while (line.length < 16384) {
                        val ch = input.read()
                        if (ch == 10 || ch == -1) break
                        line.append(ch.toChar())
                    }
                } catch (_: java.io.IOException) { return@use }
                if (!line.startsWith("GET /auth/callback?")) return@use
                val path = line.toString().substringAfter("GET ").substringBefore(' ')
                val url = "http://127.0.0.1:${server.localPort}$path".toHttpUrlOrNull() ?: return@use
                if (url.queryParameterValues("state") != listOf(state) || url.encodedPath != "/auth/callback") return@use
                val body = "Return to Tapwing to finish connecting. You can close this tab."
                val reply = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nCache-Control: no-store\r\n" +
                    "Content-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                runCatching { it.getOutputStream().write(reply.toByteArray()) }
                return url
            }
        }
    }

    suspend fun access(): String = withContext(Dispatchers.IO) {
        val account = store.read()
        if (!account.has("access")) throw ConnectionIssue("Connect ChatGPT first.")
        if (account.getLong("until") > now() + 90) return@withContext account.getString("access")
        val refresh = account.optString("refresh")
        if (refresh.isBlank()) throw ConnectionIssue("Sign in again to renew your connection.")
        val response = token(FormBody.Builder().add("grant_type", "refresh_token")
            .add("refresh_token", refresh), account.getString("client"))
        val renewed = updated(JSONObject(account.toString()), response)
        store.saveIfCurrent(account, renewed)
        renewed.getString("access")
    }

    private suspend fun token(form: FormBody.Builder, client: String) =
        network.json(Request.Builder().url("$auth/api/accounts/oauth/token")
            .post(form.add("client_id", client).add("resource", resource).build()).build())

    private fun updated(record: JSONObject, response: JSONObject): JSONObject {
        val scopes = response.optString("scope", record.optString("scope"))
        require("chatgpt.tokens.use.direct" in scopes.split(' '))
        return record.put("access", response.getString("access_token"))
            .put("until", now() + response.getLong("expires_in")).put("scope", scopes)
            .put("refresh", response.optString("refresh_token", record.optString("refresh")))
    }
}
