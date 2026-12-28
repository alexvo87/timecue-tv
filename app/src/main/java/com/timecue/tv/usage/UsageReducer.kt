package com.timecue.tv.usage

import kotlin.math.abs
import kotlin.math.min

class UsageReducer(private val newSegmentId: () -> String) {
    data class Result(val state: EngineState, val effects: List<UsageEffect>)

    fun start(
        config: UsageConfig,
        snapshot: DaySnapshot,
        display: Display,
        foreground: String?,
        at: TimePoint,
    ): Result {
        val day = markPassedMilestones(config, snapshot)
        val state = EngineState(
            config = config,
            day = day,
            display = display,
            foreground = foreground,
            lastPoint = at,
            lastPersistElapsedMs = at.elapsedMs,
            nearEndFloorMs = day.usedMs,
        )
        val effects = mutableListOf<UsageEffect>()
        return settle(state, at, effects, forcePersist = day != snapshot)
    }

    fun reduce(state: EngineState, event: UsageEvent): Result {
        val effects = mutableListOf<UsageEffect>()
        val at = event.at
        var s = if (event is UsageEvent.DayChanged) rollDay(state, event, effects)
        else advance(state, at, effects)

        var forcePersist = false
        when (event) {
            is UsageEvent.Foreground -> s = s.copy(
                foreground = event.pkg,
                overlayBlocked = s.overlayBlocked && event.pkg == s.foreground,
            )
            is UsageEvent.DisplayChanged -> s = s.copy(display = event.display)
            is UsageEvent.Tick, is UsageEvent.DayChanged -> Unit
            is UsageEvent.ConfigChanged -> {
                val budgetChanged = event.config.baseLimitMs(s.day.date) != s.baseLimitMs
                s = s.copy(
                    config = event.config,
                    day = markPassedMilestones(event.config, s.day),
                    nearEndFloorMs = if (budgetChanged) s.usedMs else s.nearEndFloorMs,
                )
                forcePersist = true
            }
            is UsageEvent.BonusApplied -> if (event.totalBonusMs != s.day.bonusMs) {
                s = s.copy(
                    day = s.day.copy(bonusMs = event.totalBonusMs),
                    nearEndFloorMs = s.usedMs,
                )
                if (s.cover == Cover.TimeUp && s.exhausted) s = s.copy(cover = Cover.None)
                forcePersist = true
            }
            is UsageEvent.ReminderClosed ->
                if (s.cover is Cover.Reminder) s = s.copy(cover = Cover.None)
            is UsageEvent.OverlayFailed -> {
                s = s.copy(
                    cover = Cover.None,
                    overlayBlocked = true,
                    overlayRetryAtElapsedMs = at.elapsedMs + OVERLAY_RETRY_MS,
                )
                effects += UsageEffect.Diag(DiagKind.OVERLAY_FAILED)
            }
            is UsageEvent.Stop -> {
                s.segment?.let { effects += UsageEffect.Persist(it, s.day) }
                if (s.cover != Cover.None) effects += UsageEffect.HideOverlay
                return Result(
                    s.copy(segment = null, cover = Cover.None, foreground = null),
                    effects,
                )
            }
        }
        return settle(s, at, effects, forcePersist)
    }

    private fun advance(
        state: EngineState,
        at: TimePoint,
        effects: MutableList<UsageEffect>,
    ): EngineState {
        val dElapsed = at.elapsedMs - state.lastPoint.elapsedMs
        val dWall = at.wallMs - state.lastPoint.wallMs
        val s = state.copy(lastPoint = at)
        val segment = state.segment ?: return s

        if (dElapsed < 0 || dElapsed > MAX_VERIFIED_GAP_MS) {
            effects += UsageEffect.Diag(DiagKind.UNVERIFIED_GAP)
            effects += UsageEffect.Persist(segment, s.day)
            return s.copy(segment = null, lastPersistElapsedMs = at.elapsedMs)
        }
        val credited = s.credit(dElapsed)
        if (abs(dWall - dElapsed) > CLOCK_JUMP_TOLERANCE_MS) {
            effects += UsageEffect.Diag(DiagKind.CLOCK_JUMP)
            effects += UsageEffect.Persist(credited.segment, credited.day)
            return credited.copy(segment = null, lastPersistElapsedMs = at.elapsedMs)
        }
        return credited
    }

    private fun rollDay(
        state: EngineState,
        event: UsageEvent.DayChanged,
        effects: MutableList<UsageEffect>,
    ): EngineState {
        val at = event.at
        val newDay = markPassedMilestones(state.config, event.snapshot)
        var carryMs = 0L
        val open = state.segment
        if (open != null) {
            val dElapsed = at.elapsedMs - state.lastPoint.elapsedMs
            val dWall = at.wallMs - state.lastPoint.wallMs
            var old = state
            if (dElapsed in 0..MAX_VERIFIED_GAP_MS) {
                val jumped = abs(dWall - dElapsed) > CLOCK_JUMP_TOLERANCE_MS
                if (jumped) {
                    effects += UsageEffect.Diag(DiagKind.CLOCK_JUMP)
                } else {
                    val intoNewDay = at.wallMs - startOfDayWallMs(newDay.date)
                    carryMs = min(intoNewDay, dElapsed).coerceAtLeast(0)
                }
                old = state.credit(dElapsed - carryMs)
            } else {
                effects += UsageEffect.Diag(DiagKind.UNVERIFIED_GAP)
            }
            effects += UsageEffect.Persist(old.segment, old.day)
        }
        var s = state.copy(
            day = newDay,
            segment = null,
            lastPoint = at,
            lastPersistElapsedMs = at.elapsedMs,
            nearEndFloorMs = newDay.usedMs,
        )
        if (open != null && carryMs > 0) {
            s = s.copy(
                segment = Segment(newSegmentId(), newDay.date, open.pkg, at.wallMs - carryMs, 0),
            ).credit(carryMs)
        }
        return s
    }

    private fun settle(
        state: EngineState,
        at: TimePoint,
        effects: MutableList<UsageEffect>,
        forcePersist: Boolean,
    ): Result {
        var s = state
        var persistNow = forcePersist
        val watching = s.foregroundTracked && s.display == Display.INTERACTIVE

        if (watching && s.exhausted) {
            val day = markPassedMilestones(s.config, s.day)
                .copy(nearEndFiredBudgetMs = s.effectiveLimitMs)
            if (day != s.day) {
                s = s.copy(day = day)
                persistNow = true
            }
            val mayShow = !s.overlayBlocked || at.elapsedMs >= s.overlayRetryAtElapsedMs
            if (s.cover != Cover.TimeUp && mayShow) {
                s = s.copy(cover = Cover.TimeUp)
                effects += UsageEffect.ShowTimeUp(s.usedMs, s.effectiveLimitMs, s.baseLimitMs)
            }
        } else {
            if (s.cover == Cover.TimeUp) {
                s = s.copy(cover = Cover.None)
                effects += UsageEffect.HideOverlay
            }
            if (watching) {
                val used = s.usedMs
                val dueMarks = s.config.activeMilestonesMin(s.day.date)
                    .filter { it !in s.day.firedMilestonesMin && used >= it * MS_PER_MIN }
                val warnMs = s.config.nearEndWarningMin * MS_PER_MIN
                val threshold = s.effectiveLimitMs - warnMs
                val nearEndDue = warnMs > 0 &&
                    s.day.nearEndFiredBudgetMs != s.effectiveLimitMs &&
                    threshold > s.nearEndFloorMs &&
                    used >= threshold
                if (dueMarks.isNotEmpty() || nearEndDue) {
                    s = s.copy(
                        day = s.day.copy(
                            firedMilestonesMin = s.day.firedMilestonesMin + dueMarks,
                            nearEndFiredBudgetMs =
                                if (nearEndDue) s.effectiveLimitMs else s.day.nearEndFiredBudgetMs,
                        ),
                    )
                    persistNow = true
                    if (!s.overlayBlocked) {
                        val kind = if (nearEndDue) ReminderKind.NEAR_END else ReminderKind.MILESTONE
                        s = s.copy(cover = Cover.Reminder(kind))
                        effects += UsageEffect.ShowReminder(kind, used, s.effectiveLimitMs)
                    }
                }
            } else if (s.cover is Cover.Reminder) {
                s = s.copy(cover = Cover.None)
                effects += UsageEffect.HideOverlay
            }
        }

        val shouldCount = watching && s.cover != Cover.TimeUp
        var persisted = false
        val open = s.segment
        if (open != null && (!shouldCount || open.pkg != s.foreground)) {
            effects += UsageEffect.Persist(open, s.day)
            s = s.copy(segment = null, lastPersistElapsedMs = at.elapsedMs)
            persisted = true
        }
        if (shouldCount && s.segment == null) {
            s = s.copy(segment = Segment(newSegmentId(), s.day.date, s.foreground!!, at.wallMs, 0))
        }
        val checkpointDue = s.segment != null &&
            at.elapsedMs - s.lastPersistElapsedMs >= CHECKPOINT_INTERVAL_MS
        if (!persisted && (persistNow || checkpointDue)) {
            effects += UsageEffect.Persist(s.segment, s.day)
            s = s.copy(lastPersistElapsedMs = at.elapsedMs)
        }
        return Result(s, effects)
    }

    private fun EngineState.credit(ms: Long): EngineState {
        val open = segment ?: return this
        if (ms <= 0) return this
        val byPkg = day.usedMsByPkg + (open.pkg to (day.usedMsByPkg[open.pkg] ?: 0L) + ms)
        return copy(
            segment = open.copy(durationMs = open.durationMs + ms),
            day = day.copy(usedMsByPkg = byPkg),
        )
    }

    private fun markPassedMilestones(config: UsageConfig, day: DaySnapshot): DaySnapshot {
        val passed = config.activeMilestonesMin(day.date).filter { day.usedMs >= it * MS_PER_MIN }
        return if (day.firedMilestonesMin.containsAll(passed)) day
        else day.copy(firedMilestonesMin = day.firedMilestonesMin + passed)
    }

    companion object {
        const val CHECKPOINT_INTERVAL_MS = 10_000L
        const val OVERLAY_RETRY_MS = 10_000L

        const val MAX_VERIFIED_GAP_MS = 15_000L
        const val CLOCK_JUMP_TOLERANCE_MS = 2_000L
    }
}
