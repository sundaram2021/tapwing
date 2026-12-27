package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.auth.refreshGrant
import io.github.sundaram2021.tapwing.cloud.Recovery
import io.github.sundaram2021.tapwing.cloud.ChatPlan
import org.json.JSONObject
import io.github.sundaram2021.tapwing.cloud.Transport
import io.github.sundaram2021.tapwing.cloud.ConnectionIssue
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.*
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Loopback only. Stall halfway through a proposed action and cancel the underlying call. */
class SlowLinkTest {
    private fun failure(status: Int, path: String = "responses", body: String = ""): ConnectionIssue {
        ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5000
            val peer = thread(isDaemon = true) {
                server.accept().use { socket ->
                    socket.soTimeout = 5000
                    val input = socket.getInputStream().bufferedReader()
                    while (!input.readLine().isNullOrEmpty()) { /* headers */ }
                    check(input.read() == 'x'.code)
                    val reply = "HTTP/1.1 $status Error\r\nRetry-After: 0\r\nConnection: close\r\n" +
                        "Content-Length: ${body.length}\r\n\r\n$body"
                    socket.getOutputStream().write(reply.toByteArray())
                }
                // A replay would hit a closed listener rather than return the original status.
                server.close()
            }
            val request = Request.Builder().url("http://127.0.0.1:${server.localPort}/$path")
                .post("x".toRequestBody()).build()
            val error = assertThrows(ConnectionIssue::class.java) {
                runBlocking { withTimeout(5000) { Transport().json(request) } }
            }
            peer.join(1000)
            return error
        }
    }

    @Test fun serviceFailureDoesNotReplaySubmissionOrPromptSignIn() {
        assertTrue(failure(503).hint.contains("temporarily"))
        for (code in listOf(403, 429, 503)) assertFalse(failure(code).needsSignIn)
    }

    @Test fun onlyRejectedCredentialsPromptSignIn() {
        assertTrue(failure(401).needsSignIn)
        val grant = """{"error":"invalid_grant"}"""
        assertTrue(failure(400, "api/accounts/oauth/token", grant).needsSignIn)
        assertFalse(failure(400, "responses", grant).needsSignIn)
    }

    private fun refreshFailure(issue: ConnectionIssue): JSONObject {
        val account = JSONObject().put("host", "phone").put("client", "app").put("sub", "subject")
            .put("access", "expired").put("refresh", "old").put("until", 1).put("scope", "openid")
        var saved = account
        val thrown = assertThrows(ConnectionIssue::class.java) {
            runBlocking {
                refreshGrant(account, { original, next ->
                    assertSame(account, original)
                    saved = next
                }) { throw issue }
            }
        }
        assertSame(issue, thrown)
        return saved
    }

    @Test fun terminalRefreshClearsOnlyCredentials() {
        val codes = listOf("invalid_grant", "invalid_refresh_token", "token_expired",
            "refresh_token_expired", "refresh_token_invalidated", "refresh_token_reused")
        for (code in codes) {
            val error = failure(400, "api/accounts/oauth/token", """{"error":"$code"}""")
            assertTrue(error.needsSignIn)
            val saved = refreshFailure(error)
            assertEquals(3, saved.length())
            assertEquals("phone", saved.getString("host"))
            assertEquals("app", saved.getString("client"))
            assertEquals("subject", saved.getString("sub"))
        }
    }

    @Test fun ambiguousOrTemporaryFailurePreservesCredentials() {
        val token = "api/accounts/oauth/token"
        for (issue in listOf(
            failure(503, token, """{"error":"invalid_grant"}"""),
            failure(429, token), failure(401, token), failure(400, token, "not JSON"),
            failure(400, token, """{"error":"invalid_client"}"""),
            failure(400, "v1/responses", """{"error":"invalid_grant"}""")
        )) {
            val saved = refreshFailure(issue)
            assertEquals("old", saved.getString("refresh"))
            assertEquals("expired", saved.getString("access"))
        }
    }

    @Test fun rejectedModelAndUsageLimitNeedDifferentRecovery() {
        val model = """{"error":{"code":"subscription_sharing_unsupported_capability","param":"model"}}"""
        val issue = failure(400, "v1/responses", model)
        assertEquals(Recovery.CHANGE_MODEL, issue.recovery)
        assertTrue(issue.hint.contains("choose another model"))
        assertNull(failure(400, "v1/responses", model.replace("model", "tools")).recovery)
        assertEquals(Recovery.CHANGE_MODEL, failure(404, "v1/responses",
            """{"error":{"code":"model_not_found"}}""").recovery)
        val limit = """{"error":{"code":"subscription_sharing_usage_limit_exceeded"}}"""
        assertEquals(Recovery.USAGE_LIMIT, failure(429, "v1/responses", limit).recovery)
        assertEquals(Recovery.RETRY_LATER, failure(503).recovery)
    }

    @Test fun stopClosesAStalledStream() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 6000
            val part = CompletableDeferred<String>()
            val closed = CountDownLatch(1)
            val peer = thread(isDaemon = true) {
                server.accept().use { socket ->
                    socket.soTimeout = 6000
                    val input = socket.getInputStream().bufferedReader()
                    while (!input.readLine().isNullOrEmpty()) { /* discard request headers */ }
                    val stream = socket.getOutputStream()
                    stream.write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n".toByteArray())
                    val delta = """data: {"type":"response.output_text.delta","delta":"ACTION open"}"""
                    for (piece in (delta+"\n\n").chunked(7)) {
                        stream.write(piece.toByteArray())
                        stream.flush()
                        Thread.sleep(12)
                    }
                    if (input.read() == -1) closed.countDown()
                }
            }
            val url = "http://127.0.0.1:${server.localPort}/stream"
            val client = Transport()
            runBlocking {
                val result = async(Dispatchers.IO) {
                    client.execute(Request.Builder().url(url).build()) { response ->
                        ChatPlan.events(checkNotNull(response.body).source()) { part.complete(it) }
                    }
                }
                assertEquals("ACTION open",withTimeout(5000) { part.await() })
                withTimeout(1500) { result.cancelAndJoin() }
                assertTrue(result.isCancelled)
            }
            assertTrue("Socket stayed open",closed.await(3,TimeUnit.SECONDS))
            peer.join(1000)
        }
    }
}
