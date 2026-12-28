package com.timecue.tv.schedule

import androidx.annotation.StringRes
import com.timecue.tv.R
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.UnknownHostException
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.net.ssl.SSLException

class HttpResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: ByteArray?,
    val tooLarge: Boolean = false,
)

fun interface HttpTransport {
    @Throws(IOException::class)
    fun get(url: String, headers: Map<String, String>, maxBytes: Int): HttpResponse
}

class UrlConnectionTransport : HttpTransport {
    override fun get(url: String, headers: Map<String, String>, maxBytes: Int): HttpResponse {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.useCaches = false
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            val status = connection.responseCode
            val responseHeaders = connection.headerFields
                .filterKeys { it != null }
                .mapKeys { it.key.lowercase() }
                .mapValues { it.value.lastOrNull().orEmpty() }
            if (status != 200) return HttpResponse(status, responseHeaders, null)

            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            connection.inputStream.use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (out.size() + read > maxBytes) {
                        return HttpResponse(status, responseHeaders, null, tooLarge = true)
                    }
                    out.write(buffer, 0, read)
                }
            }
            return HttpResponse(status, responseHeaders, out.toByteArray())
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 15_000
    }
}

enum class SyncErrorKind(val transient: Boolean, @StringRes val messageRes: Int) {
    INVALID_URL(false, R.string.sync_invalid_url),
    OFFLINE(true, R.string.sync_offline),
    TIMEOUT(true, R.string.sync_timeout),
    TLS(false, R.string.sync_tls),
    NOT_FOUND(false, R.string.sync_not_found),
    RATE_LIMITED(true, R.string.sync_rate_limited),
    SERVER(true, R.string.sync_server),
    HTTP_OTHER(false, R.string.sync_http_other),
    REDIRECT(false, R.string.sync_redirect),
    TOO_LARGE(false, R.string.sync_too_large),
    HTML(false, R.string.sync_html),
    FORMAT(false, R.string.sync_format),
}

data class SyncError(
    val kind: SyncErrorKind,
    val detailCode: String? = null,
    val detailArgs: List<String> = emptyList(),
    val retryAfterSec: Long? = null,
) {
    companion object {
        const val HTTP_STATUS = "HTTP_STATUS"
    }
}

sealed interface FetchOutcome {
    data class Fresh(
        val schedule: ParsedSchedule,
        val format: ScheduleFormat,
        val etag: String?,
        val lastModified: String?,
    ) : FetchOutcome

    data object NotModified : FetchOutcome
    data class Failed(val error: SyncError) : FetchOutcome
}

class ScheduleFetcher(private val transport: HttpTransport) {
    fun fetch(
        url: String,
        mode: FormatMode,
        etag: String? = null,
        lastModified: String? = null,
        noCache: Boolean = false,
    ): FetchOutcome {
        ScheduleUrlValidator.problem(url)?.let {
            return failed(SyncErrorKind.INVALID_URL, it.name)
        }
        val headers = buildMap {
            put("Accept", "application/json, text/csv, text/plain")
            put("User-Agent", "TimeCueTV")
            if (etag != null) put("If-None-Match", etag)
            if (lastModified != null) put("If-Modified-Since", lastModified)
            if (noCache) put("Cache-Control", "no-cache")
        }
        val conditional = etag != null || lastModified != null

        var current = url.trim()
        var redirects = 0
        while (true) {
            val response = try {
                transport.get(current, headers, ScheduleLimits.MAX_BYTES)
            } catch (e: SocketTimeoutException) {
                return failed(SyncErrorKind.TIMEOUT)
            } catch (e: SSLException) {
                return failed(SyncErrorKind.TLS)
            } catch (e: UnknownHostException) {
                return failed(SyncErrorKind.OFFLINE)
            } catch (e: ConnectException) {
                return failed(SyncErrorKind.OFFLINE)
            } catch (e: NoRouteToHostException) {
                return failed(SyncErrorKind.OFFLINE)
            } catch (e: IOException) {
                return failed(SyncErrorKind.OFFLINE)
            }
            when (response.status) {
                200 -> return readBody(current, mode, response)
                304 -> return if (conditional) FetchOutcome.NotModified else failed(SyncErrorKind.HTTP_OTHER)
                301, 302, 303, 307, 308 -> {
                    val location = response.headers["location"]
                    if (location == null || ++redirects > MAX_REDIRECTS) return failed(SyncErrorKind.REDIRECT)
                    val next = try {
                        URI(current).resolve(location).toString()
                    } catch (e: Exception) {
                        return failed(SyncErrorKind.REDIRECT)
                    }
                    if (ScheduleUrlValidator.problem(next) != null) return failed(SyncErrorKind.REDIRECT)
                    current = next
                }
                404 -> return failed(SyncErrorKind.NOT_FOUND)
                429 -> return FetchOutcome.Failed(
                    SyncError(SyncErrorKind.RATE_LIMITED, retryAfterSec = retryAfter(response)),
                )
                in 500..599 -> return FetchOutcome.Failed(
                    SyncError(SyncErrorKind.SERVER, SyncError.HTTP_STATUS, listOf(response.status.toString()), retryAfter(response)),
                )
                else -> return failed(SyncErrorKind.HTTP_OTHER, SyncError.HTTP_STATUS, listOf(response.status.toString()))
            }
        }
    }

    private fun readBody(url: String, mode: FormatMode, response: HttpResponse): FetchOutcome {
        if (response.tooLarge || response.body == null) return failed(SyncErrorKind.TOO_LARGE)
        val contentType = response.headers["content-type"]
        return try {
            val text = ScheduleText.decode(response.body)
            if (FormatDetector.looksLikeHtml(contentType, text)) return failed(SyncErrorKind.HTML)
            val format = FormatDetector.detect(mode, URI(url).path.orEmpty(), contentType, text)
            FetchOutcome.Fresh(
                schedule = ScheduleText.parse(format, text),
                format = format,
                etag = response.headers["etag"],
                lastModified = response.headers["last-modified"],
            )
        } catch (e: ScheduleFormatException) {
            failed(SyncErrorKind.FORMAT, e.problem.name, e.args)
        }
    }

    private fun retryAfter(response: HttpResponse): Long? {
        val value = response.headers["retry-after"]?.trim() ?: return null
        value.toLongOrNull()?.let { return it.coerceIn(0, MAX_RETRY_AFTER_SEC) }
        return try {
            val at = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
            Duration.between(ZonedDateTime.now(at.zone), at).seconds.coerceIn(0, MAX_RETRY_AFTER_SEC)
        } catch (e: Exception) {
            null
        }
    }

    private fun failed(kind: SyncErrorKind, detailCode: String? = null, detailArgs: List<String> = emptyList()) =
        FetchOutcome.Failed(SyncError(kind, detailCode, detailArgs))

    private companion object {
        const val MAX_REDIRECTS = 3
        const val MAX_RETRY_AFTER_SEC = 24 * 3600L
    }
}
