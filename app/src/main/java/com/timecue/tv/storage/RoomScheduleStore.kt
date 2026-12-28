package com.timecue.tv.storage

import com.timecue.tv.schedule.CacheMeta
import com.timecue.tv.schedule.Period
import com.timecue.tv.schedule.ScheduleDay
import com.timecue.tv.schedule.ScheduleFormat
import com.timecue.tv.schedule.ScheduleStore
import com.timecue.tv.schedule.SyncError
import com.timecue.tv.schedule.SyncErrorKind
import com.timecue.tv.schedule.SyncStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate

class RoomScheduleStore(private val dao: ScheduleDao) : ScheduleStore {

    override suspend fun cacheMeta(): CacheMeta? = dao.cache()?.let {
        CacheMeta(
            sourceKey = it.sourceKey,
            format = ScheduleFormat.valueOf(it.format),
            etag = it.etag,
            lastModified = it.lastModified,
            fetchedWallMs = it.fetchedWallMs,
            dayCount = it.dayCount,
            updatedAt = it.updatedAt,
        )
    }

    override suspend fun day(date: LocalDate): ScheduleDay? = dao.day(date.toString())?.let {
        ScheduleDay(
            date = date,
            periods = mapOf(
                Period.MORNING to decode(it.morning),
                Period.AFTERNOON to decode(it.afternoon),
                Period.EVENING to decode(it.evening),
            ),
            note = it.note,
        )
    }

    override suspend fun replace(meta: CacheMeta, days: List<ScheduleDay>) {
        dao.replaceSchedule(
            ScheduleCacheEntity(
                sourceKey = meta.sourceKey,
                format = meta.format.name,
                etag = meta.etag,
                lastModified = meta.lastModified,
                fetchedWallMs = meta.fetchedWallMs,
                dayCount = meta.dayCount,
                updatedAt = meta.updatedAt,
            ),
            days.map {
                ScheduleDayEntity(
                    date = it.date.toString(),
                    morning = encode(it.subjects(Period.MORNING)),
                    afternoon = encode(it.subjects(Period.AFTERNOON)),
                    evening = encode(it.subjects(Period.EVENING)),
                    note = it.note,
                )
            },
        )
    }

    override suspend fun clear() = dao.clearSchedule()

    override suspend fun status(): SyncStatus? = dao.status()?.let {
        SyncStatus(
            sourceKey = it.sourceKey,
            lastCheckWallMs = it.lastCheckWallMs,
            lastSuccessWallMs = it.lastSuccessWallMs,
            error = it.errorKind?.let { kind ->
                runCatching { SyncErrorKind.valueOf(kind) }.getOrNull()?.let { k ->
                    val parts = it.errorDetail?.split(DETAIL_SEPARATOR).orEmpty()
                    SyncError(k, parts.firstOrNull(), parts.drop(1))
                }
            },
            retryNotBeforeWallMs = it.retryNotBeforeWallMs,
        )
    }

    override suspend fun putStatus(status: SyncStatus) {
        dao.putStatus(
            SyncStatusEntity(
                sourceKey = status.sourceKey,
                lastCheckWallMs = status.lastCheckWallMs,
                lastSuccessWallMs = status.lastSuccessWallMs,
                errorKind = status.error?.kind?.name,
                errorDetail = status.error?.detailCode?.let { code ->
                    (listOf(code) + status.error.detailArgs).joinToString(DETAIL_SEPARATOR)
                },
                retryNotBeforeWallMs = status.retryNotBeforeWallMs,
            ),
        )
    }

    private companion object {
        const val DETAIL_SEPARATOR = "\u001F"
    }

    private fun encode(subjects: List<String>): String = JsonArray(subjects.map(::JsonPrimitive)).toString()

    private fun decode(text: String): List<String> =
        Json.parseToJsonElement(text).jsonArray.map { it.jsonPrimitive.content }
}
