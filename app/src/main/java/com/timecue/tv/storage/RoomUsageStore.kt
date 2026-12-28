package com.timecue.tv.storage

import com.timecue.tv.usage.DaySnapshot
import com.timecue.tv.usage.DiagKind
import com.timecue.tv.usage.MS_PER_MIN
import com.timecue.tv.usage.Segment
import com.timecue.tv.usage.UsageStore
import java.time.LocalDate

class RoomUsageStore(private val dao: UsageDao) : UsageStore {

    override suspend fun loadDay(date: LocalDate): DaySnapshot {
        val key = date.toString()
        val state = dao.dayState(key)
        return DaySnapshot(
            date = date,
            usedMsByPkg = dao.totalsFor(key).associate { it.pkg to it.totalMs },
            bonusMs = dao.bonusMinutes(key) * MS_PER_MIN,
            firedMilestonesMin = parseMarks(state?.firedMilestones),
            nearEndFiredBudgetMs = state?.nearEndFiredBudgetMs,
        )
    }

    override suspend fun commit(segment: Segment?, day: DaySnapshot) {
        dao.commit(
            segment?.let {
                SegmentEntity(it.id, it.date.toString(), it.pkg, it.startWallMs, it.durationMs)
            },
            DayStateEntity(
                date = day.date.toString(),
                firedMilestones = day.firedMilestonesMin.sorted().joinToString(","),
                nearEndFiredBudgetMs = day.nearEndFiredBudgetMs,
            ),
        )
    }

    override suspend fun grantBonus(date: LocalDate, requestId: String, minutes: Int, wallMs: Long): Long =
        dao.grantBonus(BonusGrantEntity(requestId, date.toString(), minutes, wallMs)) * MS_PER_MIN

    override suspend fun addDiag(kind: DiagKind, wallMs: Long) {
        dao.insertDiag(DiagEntity(wallMs = wallMs, kind = kind.name))
        dao.trimDiag(DIAG_KEEP)
    }

    override suspend fun prune(today: LocalDate, keepDays: Long) {
        val newest = dao.newestDate()?.let(LocalDate::parse) ?: return
        if (today.isAfter(newest.plusDays(MAX_PRUNE_GAP_DAYS))) return
        dao.pruneBefore(today.minusDays(keepDays).toString())
    }

    companion object {
        const val DIAG_KEEP = 50
        const val MAX_PRUNE_GAP_DAYS = 7L

        fun parseMarks(text: String?): Set<Int> =
            text.orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }.toSet()
    }
}
