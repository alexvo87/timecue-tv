package com.timecue.tv.usage

import android.os.SystemClock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

val FAMILY_ZONE: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")

data class TimePoint(val elapsedMs: Long, val wallMs: Long) {
    fun date(zone: ZoneId = FAMILY_ZONE): LocalDate =
        Instant.ofEpochMilli(wallMs).atZone(zone).toLocalDate()
}

fun interface Clock {
    fun now(): TimePoint
}

object SystemClockSource : Clock {
    override fun now() = TimePoint(SystemClock.elapsedRealtime(), System.currentTimeMillis())
}

fun startOfDayWallMs(date: LocalDate, zone: ZoneId = FAMILY_ZONE): Long =
    date.atStartOfDay(zone).toInstant().toEpochMilli()
