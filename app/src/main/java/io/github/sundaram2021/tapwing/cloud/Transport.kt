package io.github.sundaram2021.tapwing.cloud

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class ConnectionIssue(val hint: String) : IOException(hint)
class Transport {
    private val http = OkHttpClient.Builder()
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .callTimeout(35, TimeUnit.SECONDS)
        .build()

    /** Parse on OkHttp workers and close the socket on cancellation, including during streaming. */
    suspend fun <T> execute(request: Request, parse: (Response) -> T): T =
        suspendCancellableCoroutine { next ->
            val call = http.newCall(request)
            next.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (next.isActive) next.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            when (it.code) {
                                401 -> throw ConnectionIssue("Sign in again to reconnect this account.")
                                403 -> throw ConnectionIssue("Plan access isn’t available for this account or workspace.")
                                429 -> throw ConnectionIssue("Usage limit reached. Try on-device commands or wait for the limit to reset.")
                            }
                            if (!it.isSuccessful) throw ConnectionIssue("Provider returned ${it.code}. Nothing was run.")
                            parse(it)
                        }
                        if (next.isActive) next.resume(result)
                    } catch (e: Exception) {
                        if (next.isActive) next.resumeWithException(e)
                    }
                }
            })
        }

    suspend fun json(request: Request): JSONObject = execute(request) { response ->
        val stream = checkNotNull(response.body).source()
        if (stream.request(1024L * 1024)) throw ConnectionIssue("The provider response was too large.")
        JSONObject(stream.readUtf8())
    }
}
