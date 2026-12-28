package com.timecue.tv.schedule

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.yield
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate

data class CacheMeta(
    val sourceKey: String,
    val format: ScheduleFormat,
    val etag: String?,
    val lastModified: String?,
    val fetchedWallMs: Long,
    val dayCount: Int,
    val updatedAt: String?,
)

data class SyncStatus(
    val sourceKey: String,
    val lastCheckWallMs: Long? = null,
    val lastSuccessWallMs: Long? = null,
    val error: SyncError? = null,
    val retryNotBeforeWallMs: Long? = null,
)

interface ScheduleStore {
    suspend fun cacheMeta(): CacheMeta?
    suspend fun day(date: LocalDate): ScheduleDay?

    suspend fun replace(meta: CacheMeta, days: List<ScheduleDay>)
    suspend fun clear()
    suspend fun status(): SyncStatus?
    suspend fun putStatus(status: SyncStatus)
}

sealed interface SyncReport {
    data object NotConfigured : SyncReport
    data class Updated(val dayCount: Int) : SyncReport
    data object Unchanged : SyncReport
    data class Failed(val error: SyncError, val hasCache: Boolean) : SyncReport
    data object Waiting : SyncReport
    data object Superseded : SyncReport
}

sealed interface TomorrowView {
    data object NotConfigured : TomorrowView
    data object NeverLoaded : TomorrowView
    data class NoRecord(val savedCopy: Boolean) : TomorrowView
    data class Day(val day: ScheduleDay, val savedCopy: Boolean) : TomorrowView
}

class ScheduleRepository(
    private val store: ScheduleStore,
    private val fetcher: ScheduleFetcher,
    private val currentSource: suspend () -> SourceConfig,
    private val saveSourceConfig: suspend (String, FormatMode) -> SourceConfig,
    private val wallNow: () -> Long,
    private val io: CoroutineDispatcher,
) {
    private val writeLock = Mutex()
    private val inFlightLock = Mutex()
    private val inFlight = mutableMapOf<Long, CompletableDeferred<SyncReport>>()

    suspend fun sync(manual: Boolean): SyncReport {
        val source = currentSource()
        if (!source.configured) return SyncReport.NotConfigured

        var owner = false
        val shared = inFlightLock.withLock {
            inFlight[source.revision] ?: CompletableDeferred<SyncReport>().also {
                inFlight[source.revision] = it
                owner = true
            }
        }
        if (!owner) {
            return try {
                shared.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                yield()
                sync(manual)
            }
        }
        try {
            val report = runSync(source, manual)
            shared.complete(report)
            return report
        } catch (e: Throwable) {
            shared.completeExceptionally(e)
            throw e
        } finally {
            withContext(NonCancellable) { inFlightLock.withLock { inFlight.remove(source.revision) } }
        }
    }

    private suspend fun runSync(source: SourceConfig, manual: Boolean): SyncReport {
        val meta = store.cacheMeta()?.takeIf { it.sourceKey == source.sourceKey }
        val before = store.status()?.takeIf { it.sourceKey == source.sourceKey }
        val notBefore = before?.retryNotBeforeWallMs
        if (!manual && notBefore != null && wallNow() < notBefore) return SyncReport.Waiting

        val outcome = withContext(io) {
            fetcher.fetch(source.url, source.mode, meta?.etag, meta?.lastModified, noCache = manual)
        }
        return writeLock.withLock {
            if (currentSource().sourceKey != source.sourceKey) return@withLock SyncReport.Superseded
            val now = wallNow()
            when (outcome) {
                is FetchOutcome.Fresh -> {
                    store.replace(metaOf(source, outcome, now), outcome.schedule.days)
                    store.putStatus(SyncStatus(source.sourceKey, now, now))
                    SyncReport.Updated(outcome.schedule.days.size)
                }
                FetchOutcome.NotModified -> {
                    store.putStatus(SyncStatus(source.sourceKey, now, now))
                    SyncReport.Unchanged
                }
                is FetchOutcome.Failed -> {
                    store.putStatus(
                        SyncStatus(
                            sourceKey = source.sourceKey,
                            lastCheckWallMs = now,
                            lastSuccessWallMs = before?.lastSuccessWallMs,
                            error = outcome.error,
                            retryNotBeforeWallMs = outcome.error.retryAfterSec?.let { now + it * 1000 },
                        ),
                    )
                    SyncReport.Failed(outcome.error, hasCache = meta != null)
                }
            }
        }
    }

    suspend fun check(url: String, mode: FormatMode): FetchOutcome =
        withContext(io) { fetcher.fetch(url, mode, noCache = true) }

    suspend fun saveSource(url: String, mode: FormatMode, checked: FetchOutcome.Fresh?): SourceConfig =
        writeLock.withLock {
            val source = saveSourceConfig(url, mode)
            store.clear()
            val now = wallNow()
            if (checked != null && source.configured) {
                store.replace(metaOf(source, checked, now), checked.schedule.days)
                store.putStatus(SyncStatus(source.sourceKey, now, now))
            } else {
                store.putStatus(SyncStatus(source.sourceKey))
            }
            source
        }

    suspend fun isDue(): Boolean {
        val source = currentSource()
        if (!source.configured) return false
        val last = store.status()?.takeIf { it.sourceKey == source.sourceKey }?.lastSuccessWallMs
            ?: return true
        val age = wallNow() - last
        return age < 0 || age >= SYNC_INTERVAL_MS
    }

    suspend fun tomorrow(today: LocalDate): TomorrowView {
        val source = currentSource()
        if (!source.configured) return TomorrowView.NotConfigured
        store.cacheMeta()?.takeIf { it.sourceKey == source.sourceKey } ?: return TomorrowView.NeverLoaded
        val savedCopy = store.status()?.takeIf { it.sourceKey == source.sourceKey }?.error != null
        val day = store.day(today.plusDays(1)) ?: return TomorrowView.NoRecord(savedCopy)
        return TomorrowView.Day(day, savedCopy)
    }

    suspend fun cacheMeta(): CacheMeta? {
        val key = currentSource().sourceKey
        return store.cacheMeta()?.takeIf { it.sourceKey == key }
    }

    suspend fun status(): SyncStatus? {
        val key = currentSource().sourceKey
        return store.status()?.takeIf { it.sourceKey == key }
    }

    private fun metaOf(source: SourceConfig, fresh: FetchOutcome.Fresh, now: Long) = CacheMeta(
        sourceKey = source.sourceKey,
        format = fresh.format,
        etag = fresh.etag,
        lastModified = fresh.lastModified,
        fetchedWallMs = now,
        dayCount = fresh.schedule.days.size,
        updatedAt = fresh.schedule.updatedAt,
    )

    companion object {
        const val SYNC_INTERVAL_MS = 6 * 3600_000L
    }
}
