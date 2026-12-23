package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.cloud.ChatPlan
import io.github.sundaram2021.tapwing.cloud.Transport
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
