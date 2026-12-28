package com.nuvio.app.features.seerr

import co.touchlab.kermit.Logger
import com.nuvio.app.core.network.readBoundedResponseBody
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.contentLength
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A client of its own: no shared cookies, which could add to or replace Seerr's, no cache, and it follows no redirect. */
internal expect fun createSeerrHttpClient(): HttpClient

internal class SeerrAnswer(val status: Int, val body: String, val setCookies: List<String> = emptyList()) {
    override fun toString(): String = "SeerrAnswer(status=$status)"
}

internal object SeerrHttp {
    private val log = Logger.withTag("Seerr")
    private val client by lazy { createSeerrHttpClient() }

    /** Null when no answer came; for a POST that means it is unknown whether Seerr got it. */
    suspend fun send(method: HttpMethod, url: String, cookie: String?, json: String? = null): SeerrAnswer? = try {
        client.prepareRequest(url) {
            this.method = method
            timeout {
                connectTimeoutMillis = 6_000
                socketTimeoutMillis = 15_000
                requestTimeoutMillis = 15_000
            }
            header("Accept", "application/json")
            cookie?.let { header("Cookie", it) }
            json?.let { setBody(TextContent(it, ContentType.Application.Json)) }
        }.execute { response ->
            SeerrAnswer(
                status = response.status.value,
                body = readBoundedResponseBody(response.bodyAsChannel(), response.contentLength()),
                setCookies = response.headers.getAll("Set-Cookie").orEmpty(),
            )
        }
    } catch (error: CancellationException) {
        // A timeout can come as one too: only the caller's own end goes on.
        currentCoroutineContext().ensureActive()
        log.w { "No answer: timeout" }
        null
    } catch (error: Exception) {
        // Only the kind: the message can name the host without its scheme, which no filter would catch.
        log.w { "No answer: ${error::class.simpleName}" }
        null
    }
}
