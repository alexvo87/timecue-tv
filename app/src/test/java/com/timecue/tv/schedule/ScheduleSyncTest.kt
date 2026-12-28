package com.timecue.tv.schedule

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDate

private const val URL_A = "https://raw.githubusercontent.com/o/r/main/schedule.json"
private const val URL_B = "https://raw.githubusercontent.com/o/r/main/other.json"

private fun jsonFor(vararg dates: String): ByteArray =
    """{"schedule":[${dates.joinToString(",") { """{"date":"$it","morning":["Toán"]}""" }}]}""".toByteArray()

private fun ok(body: ByteArray, headers: Map<String, String> = emptyMap()) = HttpResponse(200, headers, body)

private class FakeTransport(var respond: (String, Map<String, String>) -> HttpResponse) : HttpTransport {
    val requests = mutableListOf<Pair<String, Map<String, String>>>()
    override fun get(url: String, headers: Map<String, String>, maxBytes: Int): HttpResponse {
        requests += url to headers
        return respond(url, headers)
    }
}

private class FakeStore : ScheduleStore {
    var meta: CacheMeta? = null
    var days: List<ScheduleDay> = emptyList()
    var syncStatus: SyncStatus? = null
    override suspend fun cacheMeta() = meta
    override suspend fun day(date: LocalDate) = days.firstOrNull { it.date == date }
    override suspend fun replace(meta: CacheMeta, days: List<ScheduleDay>) {
        this.meta = meta
        this.days = days
    }
    override suspend fun clear() {
        meta = null
        days = emptyList()
    }
    override suspend fun status() = syncStatus
    override suspend fun putStatus(status: SyncStatus) {
        syncStatus = status
    }
}

class ScheduleFetcherTest {

    private fun fetch(transport: FakeTransport, etag: String? = null, noCache: Boolean = false) =
        ScheduleFetcher(transport).fetch(URL_A, FormatMode.AUTO, etag = etag, noCache = noCache)

    private fun errorOf(outcome: FetchOutcome) = (outcome as FetchOutcome.Failed).error

    @Test
    fun `a 200 response is parsed and its validators are kept`() {
        val transport = FakeTransport { _, _ ->
            ok(jsonFor("2026-12-29"), mapOf("etag" to "\"v1\"", "last-modified" to "Mon, 28 Dec 2026 12:00:00 GMT"))
        }
        val fresh = fetch(transport) as FetchOutcome.Fresh
        assertEquals(ScheduleFormat.JSON, fresh.format)
        assertEquals(1, fresh.schedule.days.size)
        assertEquals("\"v1\"", fresh.etag)
        assertEquals("Mon, 28 Dec 2026 12:00:00 GMT", fresh.lastModified)
        assertFalse("If-None-Match" in transport.requests.single().second)
    }

    @Test
    fun `validators and no-cache are sent and 304 means not modified`() {
        val transport = FakeTransport { _, _ -> HttpResponse(304, emptyMap(), null) }
        assertEquals(FetchOutcome.NotModified, fetch(transport, etag = "\"v1\"", noCache = true))
        val headers = transport.requests.single().second
        assertEquals("\"v1\"", headers["If-None-Match"])
        assertEquals("no-cache", headers["Cache-Control"])
        assertEquals(SyncErrorKind.HTTP_OTHER, errorOf(fetch(FakeTransport { _, _ -> HttpResponse(304, emptyMap(), null) })).kind)
    }

    @Test
    fun `http failures map to their kinds and retry-after is read`() {
        fun status(code: Int, headers: Map<String, String> = emptyMap()) =
            errorOf(fetch(FakeTransport { _, _ -> HttpResponse(code, headers, null) }))
        assertEquals(SyncErrorKind.NOT_FOUND, status(404).kind)
        val limited = status(429, mapOf("retry-after" to "120"))
        assertEquals(SyncErrorKind.RATE_LIMITED, limited.kind)
        assertEquals(120L, limited.retryAfterSec)
        val server = status(503)
        assertEquals(SyncErrorKind.SERVER, server.kind)
        assertEquals(SyncError.HTTP_STATUS, server.detailCode)
        assertEquals(listOf("503"), server.detailArgs)
        assertEquals(SyncErrorKind.HTTP_OTHER, status(403).kind)
        assertTrue(SyncErrorKind.RATE_LIMITED.transient && SyncErrorKind.SERVER.transient)
        assertFalse(SyncErrorKind.NOT_FOUND.transient)
    }

    @Test
    fun `network failures map to offline and timeout`() {
        fun thrown(e: IOException) = errorOf(fetch(FakeTransport { _, _ -> throw e })).kind
        assertEquals(SyncErrorKind.OFFLINE, thrown(UnknownHostException()))
        assertEquals(SyncErrorKind.TIMEOUT, thrown(SocketTimeoutException()))
        assertEquals(SyncErrorKind.TLS, thrown(javax.net.ssl.SSLHandshakeException("bad")))
    }

    @Test
    fun `oversized, html and malformed bodies are rejected`() {
        assertEquals(
            SyncErrorKind.TOO_LARGE,
            errorOf(fetch(FakeTransport { _, _ -> HttpResponse(200, emptyMap(), null, tooLarge = true) })).kind,
        )
        assertEquals(
            SyncErrorKind.HTML,
            errorOf(fetch(FakeTransport { _, _ -> ok("<html></html>".toByteArray(), mapOf("content-type" to "text/html")) })).kind,
        )
        val bad = errorOf(fetch(FakeTransport { _, _ -> ok("""{"schedule":{}}""".toByteArray()) }))
        assertEquals(SyncErrorKind.FORMAT, bad.kind)
        assertEquals(FormatProblem.SCHEDULE_NOT_ARRAY.name, bad.detailCode)
    }

    @Test
    fun `an invalid url never reaches the network`() {
        val transport = FakeTransport { _, _ -> ok(jsonFor()) }
        val error = errorOf(ScheduleFetcher(transport).fetch("https://example.com/s.json", FormatMode.AUTO))
        assertEquals(SyncErrorKind.INVALID_URL, error.kind)
        assertEquals(ScheduleUrlValidator.Problem.WRONG_HOST.name, error.detailCode)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun `redirects are followed only to allowed addresses and only a few times`() {
        val allowed = FakeTransport { url, _ ->
            if (url == URL_A) HttpResponse(302, mapOf("location" to "/o/r/main/other.json"), null)
            else ok(jsonFor("2026-12-29"))
        }
        assertTrue(fetch(allowed) is FetchOutcome.Fresh)
        assertEquals(listOf(URL_A, URL_B), allowed.requests.map { it.first })

        val away = FakeTransport { _, _ -> HttpResponse(302, mapOf("location" to "https://evil.test/x.json"), null) }
        assertEquals(SyncErrorKind.REDIRECT, errorOf(fetch(away)).kind)
        assertEquals(1, away.requests.size)

        val loop = FakeTransport { _, _ -> HttpResponse(301, mapOf("location" to URL_A), null) }
        assertEquals(SyncErrorKind.REDIRECT, errorOf(fetch(loop)).kind)
        assertEquals(4, loop.requests.size)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleRepositoryTest {

    private class Fixture(scheduler: kotlinx.coroutines.test.TestCoroutineScheduler) {
        val store = FakeStore()
        var source = SourceConfig(URL_A, FormatMode.AUTO, 1)
        var now = 1_000_000_000_000L
        val transport = FakeTransport { _, _ -> ok(jsonFor("2026-12-29"), mapOf("etag" to "\"v1\"")) }
        val repository = ScheduleRepository(
            store = store,
            fetcher = ScheduleFetcher(transport),
            currentSource = { source },
            saveSourceConfig = { url, mode -> SourceConfig(url, mode, source.revision + 1).also { source = it } },
            wallNow = { now },
            io = StandardTestDispatcher(scheduler),
        )
    }

    @Test
    fun `a successful sync stores the schedule and later 304 keeps it`() = runTest {
        val f = Fixture(testScheduler)
        assertEquals(SyncReport.Updated(1), f.repository.sync(manual = false))
        assertEquals(f.source.sourceKey, f.store.meta?.sourceKey)
        assertEquals("\"v1\"", f.store.meta?.etag)

        f.now += 1000
        f.transport.respond = { _, headers ->
            assertEquals("\"v1\"", headers["If-None-Match"])
            HttpResponse(304, emptyMap(), null)
        }
        assertEquals(SyncReport.Unchanged, f.repository.sync(manual = false))
        assertEquals(1, f.store.days.size)
        assertEquals(f.now, f.store.syncStatus?.lastSuccessWallMs)
        assertNull(f.store.syncStatus?.error)
    }

    @Test
    fun `failures keep the last valid schedule and record the error`() = runTest {
        val f = Fixture(testScheduler)
        f.repository.sync(manual = false)
        val goodAt = f.now
        for (response in listOf<(String, Map<String, String>) -> HttpResponse>(
            { _, _ -> throw UnknownHostException() },
            { _, _ -> HttpResponse(404, emptyMap(), null) },
            { _, _ -> HttpResponse(500, emptyMap(), null) },
            { _, _ -> ok("not a schedule".toByteArray()) },
            { _, _ -> ok("""{"schedule":[{"date":"2026-02-30"}]}""".toByteArray()) },
        )) {
            f.now += 1000
            f.transport.respond = response
            val report = f.repository.sync(manual = true)
            assertTrue(report is SyncReport.Failed && report.hasCache)
            assertEquals(1, f.store.days.size)
            assertEquals(goodAt, f.store.syncStatus?.lastSuccessWallMs)
            assertEquals(f.now, f.store.syncStatus?.lastCheckWallMs)
            assertNotNull(f.store.syncStatus?.error)
        }
        assertEquals(TomorrowView.Day(f.store.days[0], savedCopy = true), f.repository.tomorrow(LocalDate.of(2026, 12, 28)))
    }

    @Test
    fun `retry-after holds back background checks but not a manual one`() = runTest {
        val f = Fixture(testScheduler)
        f.transport.respond = { _, _ -> HttpResponse(429, mapOf("retry-after" to "600"), null) }
        f.repository.sync(manual = false)
        val sent = f.transport.requests.size

        f.now += 599_000
        assertEquals(SyncReport.Waiting, f.repository.sync(manual = false))
        assertEquals(sent, f.transport.requests.size)

        f.repository.sync(manual = true)
        assertEquals(sent + 1, f.transport.requests.size)
    }

    @Test
    fun `a result for a source that was replaced mid-request is dropped`() = runTest {
        val f = Fixture(testScheduler)
        val checked = ScheduleFetcher(FakeTransport { _, _ -> ok(jsonFor("2026-12-29")) })
            .fetch(URL_B, FormatMode.AUTO) as FetchOutcome.Fresh
        var saved: SourceConfig? = null
        f.transport.respond = { _, _ ->
            saved = runBlocking { f.repository.saveSource(URL_B, FormatMode.AUTO, checked) }
            ok(jsonFor("2026-01-01", "2026-01-02"))
        }

        assertEquals(SyncReport.Superseded, f.repository.sync(manual = false))
        assertEquals(saved?.sourceKey, f.store.meta?.sourceKey)
        assertEquals(listOf(LocalDate.of(2026, 12, 29)), f.store.days.map { it.date })
        assertNull(f.store.syncStatus?.error)
    }

    @Test
    fun `overlapping requests for one source share a single download`() = runTest {
        val f = Fixture(testScheduler)
        val first = async { f.repository.sync(manual = false) }
        val second = async { f.repository.sync(manual = false) }
        assertEquals(first.await(), second.await())
        assertEquals(1, f.transport.requests.size)
    }

    @Test
    fun `saving a new source never shows the old source's schedule`() = runTest {
        val f = Fixture(testScheduler)
        f.repository.sync(manual = false)
        val today = LocalDate.of(2026, 12, 28)
        assertTrue(f.repository.tomorrow(today) is TomorrowView.Day)

        f.repository.saveSource(URL_B, FormatMode.AUTO, checked = null)
        assertEquals(TomorrowView.NeverLoaded, f.repository.tomorrow(today))
        assertNull(f.store.meta)

        f.repository.saveSource("", FormatMode.AUTO, checked = null)
        assertEquals(TomorrowView.NotConfigured, f.repository.tomorrow(today))
        assertEquals(SyncReport.NotConfigured, f.repository.sync(manual = true))
    }

    @Test
    fun `tomorrow distinguishes a missing record from a day off`() = runTest {
        val f = Fixture(testScheduler)
        f.transport.respond = { _, _ ->
            ok("""{"schedule":[{"date":"2026-12-29","note":"Nghỉ học"}]}""".toByteArray())
        }
        f.repository.sync(manual = false)
        val dayOff = f.repository.tomorrow(LocalDate.of(2026, 12, 28)) as TomorrowView.Day
        assertTrue(dayOff.day.isDayOff)
        assertFalse(dayOff.savedCopy)
        assertEquals(TomorrowView.NoRecord(savedCopy = false), f.repository.tomorrow(LocalDate.of(2026, 12, 29)))
    }

    @Test
    fun `the cache is due after six hours or when never confirmed`() = runTest {
        val f = Fixture(testScheduler)
        assertTrue(f.repository.isDue())
        f.repository.sync(manual = false)
        assertFalse(f.repository.isDue())
        f.now += ScheduleRepository.SYNC_INTERVAL_MS - 1
        assertFalse(f.repository.isDue())
        f.now += 1
        assertTrue(f.repository.isDue())
        f.now -= 10 * ScheduleRepository.SYNC_INTERVAL_MS
        assertTrue(f.repository.isDue())
    }
}
