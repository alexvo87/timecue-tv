package com.timecue.tv.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

private const val YOUTUBE = "com.google.android.youtube.tv"
private const val NETFLIX = "com.netflix.ninja"
private const val LAUNCHER = "com.google.android.tvlauncher"

private class Harness(
    config: UsageConfig = UsageConfig(trackedPackages = setOf(YOUTUBE, NETFLIX)),
    startAt: LocalDateTime = LocalDateTime.of(2026, 12, 28, 10, 0),
    snapshot: DaySnapshot? = null,
    foreground: String? = LAUNCHER,
    display: Display = Display.INTERACTIVE,
) {
    private var nextId = 0
    val reducer = UsageReducer { "seg-${nextId++}" }
    var elapsed = 1_000_000L
    var wall = startAt.atZone(FAMILY_ZONE).toInstant().toEpochMilli()
    val effects = mutableListOf<UsageEffect>()
    var state: EngineState

    init {
        val result = reducer.start(
            config, snapshot ?: DaySnapshot(startAt.toLocalDate()), display, foreground, now(),
        )
        state = result.state
        effects += result.effects
    }

    fun now() = TimePoint(elapsed, wall)

    fun send(make: (TimePoint) -> UsageEvent) {
        val at = now()
        if (at.date() != state.day.date) apply(reducer.reduce(state, UsageEvent.DayChanged(DaySnapshot(at.date()), at)))
        apply(reducer.reduce(state, make(at)))
    }

    private fun apply(result: UsageReducer.Result) {
        state = result.state
        effects += result.effects
    }

    fun advance(ms: Long) {
        elapsed += ms
        wall += ms
    }

    fun tick(seconds: Int) = repeat(seconds) {
        advance(1000)
        send { UsageEvent.Tick(it) }
    }

    fun foreground(pkg: String?) = send { UsageEvent.Foreground(pkg, it) }
    fun display(display: Display) = send { UsageEvent.DisplayChanged(display, it) }

    inline fun <reified T : UsageEffect> count() = effects.count { it is T }
    inline fun <reified T : UsageEffect> last() = effects.last { it is T } as T
    fun diags() = effects.filterIsInstance<UsageEffect.Diag>().map { it.kind }
    fun usedMin() = state.usedMs / MS_PER_MIN
}

class UsageReducerTest {
    @Test
    fun `selected apps share one budget and the launcher adds nothing`() {
        val h = Harness()
        h.tick(60)
        assertEquals(0, h.state.usedMs)

        h.foreground(YOUTUBE)
        h.tick(120)
        h.foreground(NETFLIX)
        h.tick(60)
        h.foreground(LAUNCHER)
        h.tick(300)

        assertEquals(180_000, h.state.usedMs)
        assertEquals(mapOf(YOUTUBE to 120_000L, NETFLIX to 60_000L), h.state.day.usedMsByPkg)
        assertFalse(h.state.counting)
    }

    @Test
    fun `every stored segment carries its absolute duration`() {
        val h = Harness()
        h.foreground(YOUTUBE)
        h.tick(25)
        h.foreground(LAUNCHER)

        val writes = h.effects.filterIsInstance<UsageEffect.Persist>().mapNotNull { it.segment }
        assertEquals(listOf(10_000L, 20_000L, 25_000L), writes.map { it.durationMs })
        assertEquals(1, writes.map { it.id }.distinct().size)
    }

    @Test
    fun `a paused display or screensaver is not counted and wake resumes`() {
        val h = Harness(foreground = YOUTUBE)
        h.tick(30)
        h.display(Display.DREAMING)
        h.advance(600_000)
        h.display(Display.OFF)
        h.advance(3_600_000)
        h.display(Display.INTERACTIVE)
        h.tick(30)
        assertEquals(60_000, h.state.usedMs)
    }

    @Test
    fun `an unknown foreground pauses counting until it is known again`() {
        val h = Harness(foreground = YOUTUBE)
        h.tick(10)
        h.foreground(null)
        h.tick(50)
        h.foreground(YOUTUBE)
        h.tick(10)
        assertEquals(20_000, h.state.usedMs)
    }

    @Test
    fun `a reminder mark shows once and marks passed before a restart stay silent`() {
        val h = Harness(foreground = YOUTUBE)
        h.tick(60 * 60 + 30)
        assertEquals(1, h.count<UsageEffect.ShowReminder>())
        assertEquals(ReminderKind.MILESTONE, h.last<UsageEffect.ShowReminder>().kind)
        assertEquals(setOf(60), h.state.day.firedMilestonesMin)
        assertTrue(h.effects.filterIsInstance<UsageEffect.Persist>().any { 60 in it.day.firedMilestonesMin })

        val restarted = Harness(snapshot = h.state.day, foreground = YOUTUBE)
        restarted.tick(120)
        assertEquals(0, restarted.count<UsageEffect.ShowReminder>())

        val lost = Harness(snapshot = h.state.day.copy(firedMilestonesMin = emptySet()), foreground = YOUTUBE)
        lost.tick(120)
        assertEquals(0, lost.count<UsageEffect.ShowReminder>())
    }

    @Test
    fun `the reminder keeps counting and closes without a second popup`() {
        val h = Harness(foreground = YOUTUBE)
        h.tick(3600)
        assertEquals(Cover.Reminder(ReminderKind.MILESTONE), h.state.cover)
        h.tick(15)
        h.send { UsageEvent.ReminderClosed(it) }
        h.tick(60)
        assertEquals(Cover.None, h.state.cover)
        assertEquals(3675_000, h.state.usedMs)
        assertEquals(1, h.count<UsageEffect.ShowReminder>())
    }

    @Test
    fun `a mark and the near-end warning reached together give one reminder`() {
        val config = UsageConfig(
            dailyLimitMin = 10, milestonesMin = listOf(5), nearEndWarningMin = 5,
            trackedPackages = setOf(YOUTUBE),
        )
        val h = Harness(config, foreground = YOUTUBE)
        h.tick(5 * 60)
        assertEquals(1, h.count<UsageEffect.ShowReminder>())
        assertEquals(ReminderKind.NEAR_END, h.last<UsageEffect.ShowReminder>().kind)
        assertEquals(setOf(5), h.state.day.firedMilestonesMin)
        h.tick(60)
        assertEquals(1, h.count<UsageEffect.ShowReminder>())
    }

    @Test
    fun `the near-end warning shows once per budget level and again after a bonus`() {
        val config = UsageConfig(dailyLimitMin = 10, milestonesMin = emptyList(), trackedPackages = setOf(YOUTUBE))
        val h = Harness(config, foreground = YOUTUBE)
        h.tick(5 * 60)
        assertEquals(1, h.count<UsageEffect.ShowReminder>())
        h.send { UsageEvent.ReminderClosed(it) }
        h.tick(5 * 60)
        assertEquals(Cover.TimeUp, h.state.cover)

        h.send { UsageEvent.BonusApplied(15 * MS_PER_MIN, it) }
        assertEquals(Cover.None, h.state.cover)
        h.tick(10 * 60)
        assertEquals(2, h.count<UsageEffect.ShowReminder>())
        h.tick(5 * 60)
        assertEquals(Cover.TimeUp, h.state.cover)
        assertEquals(2, h.count<UsageEffect.ShowReminder>())
    }

    @Test
    fun `a session that starts past the warning point does not warn late`() {
        val config = UsageConfig(dailyLimitMin = 10, milestonesMin = emptyList(), trackedPackages = setOf(YOUTUBE))
        val day = DaySnapshot(LocalDate.of(2026, 12, 28), mapOf(YOUTUBE to 7 * MS_PER_MIN))
        val h = Harness(config, snapshot = day, foreground = YOUTUBE)
        h.tick(120)
        assertEquals(0, h.count<UsageEffect.ShowReminder>())
        h.tick(60)
        assertEquals(Cover.TimeUp, h.state.cover)
    }

    @Test
    fun `time up covers the app, stops counting and comes back when the app is reopened`() {
        val config = UsageConfig(dailyLimitMin = 2, milestonesMin = emptyList(), nearEndWarningMin = 0, trackedPackages = setOf(YOUTUBE))
        val h = Harness(config, foreground = YOUTUBE)
        h.tick(119)
        assertEquals(Cover.None, h.state.cover)
        h.tick(1)
        assertEquals(Cover.TimeUp, h.state.cover)
        assertEquals(1, h.count<UsageEffect.ShowTimeUp>())

        h.tick(300)
        assertEquals(120_000, h.state.usedMs)
        assertEquals(1, h.count<UsageEffect.ShowTimeUp>())

        h.foreground(LAUNCHER)
        assertEquals(Cover.None, h.state.cover)
        assertEquals(1, h.count<UsageEffect.HideOverlay>())

        h.foreground(YOUTUBE)
        assertEquals(Cover.TimeUp, h.state.cover)
        assertEquals(2, h.count<UsageEffect.ShowTimeUp>())
    }

    @Test
    fun `a limit of zero locks the selected apps at once`() {
        val config = UsageConfig(dailyLimitMin = 0, trackedPackages = setOf(YOUTUBE))
        val h = Harness(config)
        h.foreground(YOUTUBE)
        assertEquals(Cover.TimeUp, h.state.cover)
        assertEquals(0, h.state.usedMs)
    }

    @Test
    fun `time up replaces a reminder that is still on screen`() {
        val config = UsageConfig(dailyLimitMin = 6, milestonesMin = emptyList(), nearEndWarningMin = 5, trackedPackages = setOf(YOUTUBE))
        val day = DaySnapshot(LocalDate.of(2026, 12, 28), mapOf(YOUTUBE to 50_000L))
        val h = Harness(config, snapshot = day, foreground = YOUTUBE)
        h.tick(10)
        assertEquals(Cover.Reminder(ReminderKind.NEAR_END), h.state.cover)
        h.send { UsageEvent.ConfigChanged(config.copy(dailyLimitMin = 1), it) }
        assertEquals(Cover.TimeUp, h.state.cover)
    }

    @Test
    fun `a bonus adds to the limit, keeps the used time and applies once`() {
        val config = UsageConfig(dailyLimitMin = 2, milestonesMin = emptyList(), nearEndWarningMin = 0, trackedPackages = setOf(YOUTUBE))
        val h = Harness(config, foreground = YOUTUBE)
        h.tick(120)
        h.send { UsageEvent.BonusApplied(30 * MS_PER_MIN, it) }
        h.send { UsageEvent.BonusApplied(30 * MS_PER_MIN, it) }

        assertEquals(120_000, h.state.usedMs)
        assertEquals(32 * MS_PER_MIN, h.state.effectiveLimitMs)
        assertEquals(Cover.None, h.state.cover)
        h.tick(60)
        assertEquals(180_000, h.state.usedMs)
    }

    @Test
    fun `lowering the limit below the used time takes effect at the next evaluation`() {
        val h = Harness(foreground = YOUTUBE)
        h.tick(600)
        h.send { UsageEvent.ConfigChanged(h.state.config.copy(dailyLimitMin = 5), it) }
        assertEquals(Cover.TimeUp, h.state.cover)
        assertEquals(600_000, h.state.usedMs)
    }

    @Test
    fun `a mark added below the current use is not shown late`() {
        val h = Harness(foreground = YOUTUBE)
        h.tick(600)
        h.send { UsageEvent.ConfigChanged(h.state.config.copy(milestonesMin = listOf(5, 60)), it) }
        h.tick(60)
        assertEquals(0, h.count<UsageEffect.ShowReminder>())
        assertTrue(5 in h.state.day.firedMilestonesMin)
    }

    @Test
    fun `a stretch nobody watched is not counted`() {
        val h = Harness(foreground = YOUTUBE)
        h.tick(30)
        h.advance(600_000)
        h.send { UsageEvent.Tick(it) }
        h.tick(30)
        assertEquals(60_000, h.state.usedMs)
        assertTrue(DiagKind.UNVERIFIED_GAP in h.diags())
    }

    @Test
    fun `a clock jump adds no fake time and starts a new segment`() {
        val h = Harness(foreground = YOUTUBE)
        h.tick(30)
        val first = h.state.segment!!.id
        h.wall += 3 * 3_600_000L
        h.tick(1)
        h.tick(29)
        h.wall -= 5 * 3_600_000L
        h.tick(1)
        h.tick(29)

        assertEquals(90_000, h.state.usedMs)
        assertEquals(2, h.diags().count { it == DiagKind.CLOCK_JUMP })
        assertNotEquals(first, h.state.segment!!.id)
        assertEquals(LocalDate.of(2026, 12, 28), h.state.day.date)
    }

    @Test
    fun `a session across midnight is split between the two days`() {
        val h = Harness(startAt = LocalDateTime.of(2026, 12, 28, 23, 59, 30), foreground = YOUTUBE)
        h.advance(500)
        h.tick(60)

        val oldDay = h.effects.filterIsInstance<UsageEffect.Persist>()
            .last { it.day.date == LocalDate.of(2026, 12, 28) }
        assertEquals(30_000, oldDay.segment!!.durationMs)
        assertEquals(30_000, oldDay.day.usedMs)
        assertEquals(LocalDate.of(2026, 12, 29), h.state.day.date)
        assertEquals(30_500, h.state.usedMs)
        assertEquals(LocalDate.of(2026, 12, 29), h.state.segment!!.date)
    }

    @Test
    fun `a new day starts with a fresh budget and no bonus from yesterday`() {
        val config = UsageConfig(dailyLimitMin = 1, milestonesMin = emptyList(), nearEndWarningMin = 0, trackedPackages = setOf(YOUTUBE))
        val h = Harness(config, startAt = LocalDateTime.of(2026, 12, 28, 23, 50), foreground = YOUTUBE)
        h.tick(60)
        h.send { UsageEvent.BonusApplied(15 * MS_PER_MIN, it) }
        assertEquals(16 * MS_PER_MIN, h.state.effectiveLimitMs)

        h.foreground(LAUNCHER)
        h.advance(20 * 60_000)
        h.foreground(YOUTUBE)
        assertEquals(LocalDate.of(2026, 12, 29), h.state.day.date)
        assertEquals(0, h.state.day.bonusMs)
        assertEquals(1 * MS_PER_MIN, h.state.effectiveLimitMs)
        assertEquals(Cover.None, h.state.cover)
    }

    @Test
    fun `a weekday override replaces the general limit for that day`() {
        val monday = LocalDate.of(2026, 12, 28)
        val config = UsageConfig(dailyLimitMin = 120, weekdayLimitMin = mapOf(monday.dayOfWeek to 30))
        assertEquals(30, config.baseLimitMin(monday))
        assertEquals(120, config.baseLimitMin(monday.plusDays(1)))
        val marks = config.copy(milestonesMin = listOf(0, -5, 20, 30, 60))
        assertEquals(listOf(20), marks.activeMilestonesMin(monday))
        assertEquals(listOf(20, 30, 60), marks.activeMilestonesMin(monday.plusDays(1)))
    }

    @Test
    fun `a failed time-up screen is tried again after a pause, not on every tick`() {
        val config = UsageConfig(dailyLimitMin = 1, milestonesMin = emptyList(), nearEndWarningMin = 0, trackedPackages = setOf(YOUTUBE))
        val h = Harness(config, foreground = YOUTUBE)
        h.tick(60)
        assertEquals(1, h.count<UsageEffect.ShowTimeUp>())
        h.send { UsageEvent.OverlayFailed(it) }
        h.tick(9)
        assertEquals(1, h.count<UsageEffect.ShowTimeUp>())
        assertTrue(DiagKind.OVERLAY_FAILED in h.diags())
        h.tick(1)
        assertEquals(2, h.count<UsageEffect.ShowTimeUp>())
        h.tick(60)
        assertEquals(2, h.count<UsageEffect.ShowTimeUp>())

        h.send { UsageEvent.OverlayFailed(it) }
        h.foreground(LAUNCHER)
        h.foreground(YOUTUBE)
        assertEquals(3, h.count<UsageEffect.ShowTimeUp>())
    }

    @Test
    fun `a failed reminder does not stop the time-up screen later`() {
        val config = UsageConfig(dailyLimitMin = 2, milestonesMin = listOf(1), nearEndWarningMin = 0, trackedPackages = setOf(YOUTUBE))
        val h = Harness(config, foreground = YOUTUBE)
        h.tick(60)
        assertEquals(1, h.count<UsageEffect.ShowReminder>())
        h.send { UsageEvent.OverlayFailed(it) }
        h.tick(60)
        assertEquals(1, h.count<UsageEffect.ShowTimeUp>())
    }

    @Test
    fun `a bonus smaller than the overrun shows the time-up screen again with new numbers`() {
        val config = UsageConfig(dailyLimitMin = 2, milestonesMin = emptyList(), nearEndWarningMin = 0, trackedPackages = setOf(YOUTUBE))
        val h = Harness(config, foreground = YOUTUBE)
        h.tick(120)
        h.send { UsageEvent.ConfigChanged(config.copy(dailyLimitMin = 1), it) }
        val before = h.count<UsageEffect.ShowTimeUp>()
        h.send { UsageEvent.BonusApplied(30_000, it) }
        assertEquals(before + 1, h.count<UsageEffect.ShowTimeUp>())
        assertEquals(90_000L, h.last<UsageEffect.ShowTimeUp>().limitMs)
        assertEquals(Cover.TimeUp, h.state.cover)
    }

    @Test
    fun `stopping the service stores the open segment and removes the overlay`() {
        val h = Harness(foreground = YOUTUBE)
        h.tick(7)
        h.send { UsageEvent.Stop(it) }
        assertEquals(7_000, h.last<UsageEffect.Persist>().segment!!.durationMs)
        assertNull(h.state.segment)
        assertEquals(0, h.usedMin())
    }
}
