package com.timecue.tv.usage

import java.time.DayOfWeek
import java.time.LocalDate

const val MS_PER_MIN = 60_000L

data class UsageConfig(
    val dailyLimitMin: Int = 120,
    val weekdayLimitMin: Map<DayOfWeek, Int> = emptyMap(),
    val milestonesMin: List<Int> = listOf(60),
    val nearEndWarningMin: Int = 5,
    val trackedPackages: Set<String> = emptySet(),
) {
    fun baseLimitMin(date: LocalDate): Int =
        (weekdayLimitMin[date.dayOfWeek] ?: dailyLimitMin).coerceAtLeast(0)

    fun baseLimitMs(date: LocalDate): Long = baseLimitMin(date) * MS_PER_MIN

    fun activeMilestonesMin(date: LocalDate): List<Int> {
        val limit = baseLimitMin(date)
        return milestonesMin.filter { it in 1 until limit }.distinct().sorted()
    }
}

data class DaySnapshot(
    val date: LocalDate,
    val usedMsByPkg: Map<String, Long> = emptyMap(),
    val bonusMs: Long = 0,
    val firedMilestonesMin: Set<Int> = emptySet(),
    val nearEndFiredBudgetMs: Long? = null,
) {
    val usedMs: Long get() = usedMsByPkg.values.sum()
}

data class Segment(
    val id: String,
    val date: LocalDate,
    val pkg: String,
    val startWallMs: Long,
    val durationMs: Long,
)

enum class Display { INTERACTIVE, DREAMING, OFF }

enum class ReminderKind { MILESTONE, NEAR_END }

sealed interface Cover {
    data object None : Cover
    data class Reminder(val kind: ReminderKind) : Cover
    data object TimeUp : Cover
}

enum class DiagKind {
    UNVERIFIED_GAP,
    CLOCK_JUMP,
    OVERLAY_FAILED,
    HOME_FAILED,
    SERVICE_CONNECTED,
    SERVICE_STOPPED,
    USAGE_ACCESS_MISSING,
    STORE_FAILED,
}

sealed interface UsageEvent {
    val at: TimePoint

    data class Foreground(val pkg: String?, override val at: TimePoint) : UsageEvent
    data class DisplayChanged(val display: Display, override val at: TimePoint) : UsageEvent
    data class Tick(override val at: TimePoint) : UsageEvent
    data class ConfigChanged(val config: UsageConfig, override val at: TimePoint) : UsageEvent
    data class BonusApplied(val totalBonusMs: Long, override val at: TimePoint) : UsageEvent
    data class DayChanged(val snapshot: DaySnapshot, override val at: TimePoint) : UsageEvent
    data class ReminderClosed(override val at: TimePoint) : UsageEvent
    data class OverlayFailed(override val at: TimePoint) : UsageEvent
    data class Stop(override val at: TimePoint) : UsageEvent
}

sealed interface UsageEffect {
    data class Persist(val segment: Segment?, val day: DaySnapshot) : UsageEffect
    data class ShowReminder(
        val kind: ReminderKind,
        val usedMs: Long,
        val limitMs: Long,
    ) : UsageEffect
    data class ShowTimeUp(val usedMs: Long, val limitMs: Long, val baseLimitMs: Long) : UsageEffect
    data object HideOverlay : UsageEffect
    data class Diag(val kind: DiagKind) : UsageEffect
}

data class EngineState(
    val config: UsageConfig,
    val day: DaySnapshot,
    val display: Display,
    val foreground: String?,
    val cover: Cover = Cover.None,
    val segment: Segment? = null,
    val lastPoint: TimePoint,
    val lastPersistElapsedMs: Long,
    val nearEndFloorMs: Long,
    val overlayBlocked: Boolean = false,
    val overlayRetryAtElapsedMs: Long = 0,
) {
    val usedMs: Long get() = day.usedMs
    val baseLimitMs: Long get() = config.baseLimitMs(day.date)
    val effectiveLimitMs: Long get() = baseLimitMs + day.bonusMs
    val remainingMs: Long get() = (effectiveLimitMs - usedMs).coerceAtLeast(0)
    val exhausted: Boolean get() = usedMs >= effectiveLimitMs
    val foregroundTracked: Boolean get() = foreground != null && foreground in config.trackedPackages
    val counting: Boolean get() = segment != null
}
