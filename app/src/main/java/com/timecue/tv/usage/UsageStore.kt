package com.timecue.tv.usage

import java.time.LocalDate

interface UsageStore {
    suspend fun loadDay(date: LocalDate): DaySnapshot

    suspend fun commit(segment: Segment?, day: DaySnapshot)

    suspend fun grantBonus(date: LocalDate, requestId: String, minutes: Int, wallMs: Long): Long

    suspend fun addDiag(kind: DiagKind, wallMs: Long)

    suspend fun prune(today: LocalDate, keepDays: Long = 30)
}
