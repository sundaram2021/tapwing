package io.github.sundaram2021.tapwing.auth

import io.github.sundaram2021.tapwing.cloud.ConnectionIssue
import io.github.sundaram2021.tapwing.cloud.Recovery
import io.github.sundaram2021.tapwing.cloud.Transport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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

// Activity and service clients share a single rotating registration on this device.
private val refreshLock = Mutex()

private fun registrationOnly(record: JSONObject) = JSONObject()
    .put("host", record.getString("host")).put("client", record.getString("client"))
    .put("sub", record.getString("sub"))

internal suspend fun refreshGrant(
    account: JSONObject,
    saveIfCurrent: (JSONObject, JSONObject) -> Unit,
    exchange: suspend (String) -> JSONObject
): JSONObject {
    val refresh = account.optString("refresh")
    val response = try {
        if (refresh.isBlank()) throw ConnectionIssue("Sign in again to renew your connection.",
            needsSignIn = true, recovery = Recovery.INVALID_GRANT)
        exchange(refresh)
    } catch (issue: ConnectionIssue) {
        if (issue.recovery == Recovery.INVALID_GRANT) saveIfCurrent(account, registrationOnly(account))
        throw issue
    }
    val renewed = credentials(account, response, System.currentTimeMillis() / 1000)
    saveIfCurrent(account, renewed)
    return renewed
}

internal fun credentials(record: JSONObject, response: JSONObject, receivedAt: Long): JSONObject {
    val scopes = response.optString("scope", record.optString("scope"))
    if ("chatgpt.tokens.use.direct" !in scopes.split(' ')) {
        return registrationOnly(record)
    }
    val access = response.getString("access_token")
    require(access.isNotBlank() && response.optString("token_type", "Bearer").equals("Bearer", true))
    val lifetime = response.getLong("expires_in")
    require(lifetime > 0)
    return JSONObject(record.toString()).put("access", access)
        .put("until", receivedAt + lifetime).put("scope", scopes)
        .put("refresh", response.optString("refresh_token", record.optString("refresh")))
}

private fun JSONObject.planAccess(): String {
    if (!has("access") || "chatgpt.tokens.use.direct" !in optString("scope").split(' ')) {
        throw ConnectionIssue("Authorize ChatGPT plan use or continue with local commands.", needsSignIn = true)
    }
    return getString("access")
}

/** OpenAI's dynamic client flow for locally run clients. No shared credential or web relay. */
class ChatLogin(private val store: Vault, private val network: Transport) {
    private val random = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private fun secret() = encoder.encodeToString(ByteArray(32).also { random.nextBytes(it) })
    private fun now() = System.currentTimeMillis() / 1000
    private val resource = "https://api.openai.com/v1"
    private val auth = "https://auth.openai.com"

    suspend fun connect(onReturn: () -> Unit, openBrowser: (String) -> Unit) = withContext(Dispatchers.IO) {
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
            val callback = withTimeoutOrNull(180000) { accept(server, state, returning) }
                ?: throw ConnectionIssue("No response from the browser in 3 minutes. Retry and complete sign-in in the new tab.")
            callback to uri
        }
        withContext(Dispatchers.Main) { onReturn() }
        val issued = callback.queryParameter("client_id") ?: returning
        val response = token(FormBody.Builder()
            .add("grant_type", "authorization_code").add("code", requireNotNull(callback.queryParameter("code")))
            .add("code_verifier", verifier).add("redirect_uri", redirect), issued)
        val receivedAt = now()
        val keys = network.json(Request.Builder().url("$auth/.well-known/jwks.json").build())
        val subject = Identity.subject(response.getString("id_token"), keys, issued, nonce, now())
        require(!saved.has("sub") || subject == saved.getString("sub"))
        val record = JSONObject().put("host", saved.getString("host")).put("client", issued).put("sub", subject)
        val connected = credentials(record, response, receivedAt)
        currentCoroutineContext().ensureActive()
        store.saveIfCurrent(saved, connected)
        connected.planAccess()
        Unit
    }

    internal suspend fun accept(server: ServerSocket, state: String, returning: String): HttpUrl {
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
                val failure = callbackFailure(url, returning)
                val body = failure ?: "Response received. Return to Tapwing to check whether sign-in succeeded."
                val reply = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nCache-Control: no-store\r\n" +
                    "Content-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                runCatching { it.getOutputStream().write(reply.toByteArray()) }
                if (failure != null) throw ConnectionIssue(failure)
                return url
            }
        }
    }

    private fun callbackFailure(url: HttpUrl, returning: String): String? {
        if ("error" in url.queryParameterNames) {
            return if (url.queryParameter("error") == "access_denied") {
                "Sign-in canceled or permission declined. Return to Tapwing."
            } else "ChatGPT sign-in failed. Return to Tapwing to retry."
        }
        val clients = url.queryParameterValues("client_id")
        val issued = if (clients.isEmpty()) returning else clients.singleOrNull()
        if (issued.isNullOrBlank() || issued == "dynamic_agent_client" ||
            (returning.isNotEmpty() && issued != returning) ||
            url.queryParameterValues("code").singleOrNull().isNullOrBlank()) {
            return "Incomplete or mismatched sign-in response. Return to Tapwing to retry."
        }
        return null
    }

    suspend fun access(): String = withContext(Dispatchers.IO) {
        refreshLock.withLock {
            val account = store.read()
            val access = account.planAccess()
            if (account.getLong("until") > now() + 90) return@withLock access
            refreshGrant(account, store::saveIfCurrent) { refresh ->
                token(FormBody.Builder().add("grant_type", "refresh_token")
                    .add("refresh_token", refresh), account.getString("client"))
            }.planAccess()
        }
    }

    private suspend fun token(form: FormBody.Builder, client: String) =
        network.json(Request.Builder().url("$auth/api/accounts/oauth/token")
            .post(form.add("client_id", client).add("resource", resource).build()).build())
}
