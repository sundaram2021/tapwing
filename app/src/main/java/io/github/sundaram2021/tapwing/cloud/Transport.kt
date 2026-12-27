package io.github.sundaram2021.tapwing.cloud

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class Recovery { INVALID_GRANT, CHANGE_MODEL, USAGE_LIMIT, RETRY_LATER }

class ConnectionIssue(
    val hint: String,
    val needsSignIn: Boolean = false,
    val recovery: Recovery? = null
) : IOException(hint)

private fun temporaryFailure() = ConnectionIssue(
    "ChatGPT is temporarily unavailable. Try later or use local commands.",
    recovery = Recovery.RETRY_LATER
)

internal fun planIssue(error: JSONObject): ConnectionIssue? {
    val code = error.optString("code")
    return when {
        code == "subscription_sharing_usage_limit_exceeded" -> ConnectionIssue(
            "ChatGPT usage limit reached. Check Usage in ChatGPT settings or use local commands.",
            recovery = Recovery.USAGE_LIMIT
        )
        code == "subscription_sharing_usage_unavailable" ||
            code == "subscription_sharing_user_unavailable" -> temporaryFailure()
        code == "model_not_found" || code == "model_not_available" ||
            (code == "subscription_sharing_unsupported_capability" && error.optString("param") == "model") ->
            ConnectionIssue("Model unavailable. Refresh ChatGPT models and choose another model.",
                recovery = Recovery.CHANGE_MODEL)
        else -> null
    }
}

private val rejectedGrants = setOf(
    "invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired",
    "refresh_token_invalidated", "refresh_token_reused"
)

private class SingleSubmission(private val body: RequestBody) : RequestBody() {
    override fun contentType() = body.contentType()
    override fun contentLength() = body.contentLength()
    override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
    override fun isOneShot() = true
}

private fun Exception.forUser() = when (this) {
    is UnknownHostException -> ConnectionIssue("Can’t reach ChatGPT. Check your connection or use local commands.")
    is InterruptedIOException -> ConnectionIssue("ChatGPT timed out. Try text only or use local commands.")
    else -> this
}

private fun Response.issue(): ConnectionIssue {
    if (code in 400..499) {
        val body = runCatching { JSONObject(peekBody(8192).string()) }.getOrNull()
        val error = body?.optJSONObject("error")
        if (request.url.encodedPath == "/api/accounts/oauth/token") {
            val reason = error?.optString("code") ?: body?.optString("error")
            if (code in listOf(400, 401, 403) && reason in rejectedGrants) {
                return ConnectionIssue("Sign in again to renew your connection.",
                    needsSignIn = true, recovery = Recovery.INVALID_GRANT)
            }
            if (reason == "invalid_client") return ConnectionIssue("ChatGPT sign-in configuration needs attention.")
        } else if (error != null) {
            planIssue(error)?.let { return it }
        }
    }
    return when (code) {
        401 -> ConnectionIssue("Sign in again to reconnect this account.", needsSignIn = true)
        403 -> ConnectionIssue("Plan access isn’t available for this account or workspace.")
        429 -> ConnectionIssue("ChatGPT usage limited. Check Usage in ChatGPT settings or use local commands.")
        in 500..599 -> temporaryFailure()
        else -> ConnectionIssue("Provider returned $code. Nothing was run.")
    }
}

class Transport {
    private val http = OkHttpClient.Builder()
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(35, TimeUnit.SECONDS)
        .build()

    /** Parse on OkHttp workers and close the socket on cancellation, including during streaming. */
    suspend fun <T> execute(request: Request, parse: (Response) -> T): T =
        suspendCancellableCoroutine { next ->
            // OkHttp can follow 503 Retry-After: 0 even with connection retries disabled.
            val submission = request.body?.let {
                request.newBuilder().method(request.method, SingleSubmission(it)).build()
            } ?: request
            val call = http.newCall(submission)
            if (request.header("Accept") == "text/event-stream") {
                call.timeout().timeout(120, TimeUnit.SECONDS)
            }
            next.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (next.isActive) next.resumeWithException(e.forUser())
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            if (!it.isSuccessful) throw it.issue()
                            parse(it)
                        }
                        if (next.isActive) next.resume(result)
                    } catch (e: Exception) {
                        if (next.isActive) next.resumeWithException(e.forUser())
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
