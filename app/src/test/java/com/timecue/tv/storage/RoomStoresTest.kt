package com.timecue.tv.storage

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.timecue.tv.schedule.CacheMeta
import com.timecue.tv.schedule.FormatProblem
import com.timecue.tv.schedule.Period
import com.timecue.tv.schedule.ScheduleDay
import com.timecue.tv.schedule.ScheduleFormat
import com.timecue.tv.schedule.SyncError
import com.timecue.tv.schedule.SyncErrorKind
import com.timecue.tv.schedule.SyncStatus
import com.timecue.tv.usage.DaySnapshot
import com.timecue.tv.usage.DiagKind
import com.timecue.tv.usage.Segment
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29])
class RoomStoresTest {

    private lateinit var db: AppDatabase
    private lateinit var usage: RoomUsageStore
    private lateinit var schedule: RoomScheduleStore
    private val today: LocalDate = LocalDate.of(2026, 12, 28)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        usage = RoomUsageStore(db.usageDao())
        schedule = RoomScheduleStore(db.scheduleDao())
    }

    @After
    fun tearDown() = db.close()

    private fun segment(id: String, pkg: String, durationMs: Long, date: LocalDate = today) =
        Segment(id, date, pkg, startWallMs = 1000, durationMs = durationMs)

    @Test
    fun `a replayed or stale checkpoint neither adds nor loses time`() = runBlocking {
        val day = DaySnapshot(today)
        usage.commit(segment("s1", "app.video", 10_000), day)
        usage.commit(segment("s1", "app.video", 20_000), day)
        usage.commit(segment("s1", "app.video", 20_000), day)
        usage.commit(segment("s1", "app.video", 15_000), day)
        usage.commit(segment("s2", "app.films", 5_000), day)

        val loaded = usage.loadDay(today)
        assertEquals(mapOf("app.video" to 20_000L, "app.films" to 5_000L), loaded.usedMsByPkg)
        assertEquals(25_000L, loaded.usedMs)
    }

    @Test
    fun `the day's reminder state is saved with the checkpoint`() = runBlocking {
        usage.commit(null, DaySnapshot(today, firedMilestonesMin = setOf(60, 30), nearEndFiredBudgetMs = 7_200_000))
        val loaded = usage.loadDay(today)
        assertEquals(setOf(30, 60), loaded.firedMilestonesMin)
        assertEquals(7_200_000L, loaded.nearEndFiredBudgetMs)
        assertEquals(DaySnapshot(today.plusDays(1)), usage.loadDay(today.plusDays(1)))
    }

    @Test
    fun `a grant is applied once per request and only to its own day`() = runBlocking {
        assertEquals(15 * 60_000L, usage.grantBonus(today, "r1", 15, 1))
        assertEquals(15 * 60_000L, usage.grantBonus(today, "r1", 15, 2))
        assertEquals(15 * 60_000L, usage.grantBonus(today, "r1", 60, 3))
        assertEquals(45 * 60_000L, usage.grantBonus(today, "r2", 30, 4))
        assertEquals(45 * 60_000L, usage.loadDay(today).bonusMs)
        assertEquals(0L, usage.loadDay(today.plusDays(1)).bonusMs)
    }

    @Test
    fun `usage older than thirty days is removed`() = runBlocking {
        val old = today.minusDays(31)
        val edge = today.minusDays(30)
        usage.commit(segment("old", "app.video", 1000, old), DaySnapshot(old, firedMilestonesMin = setOf(60)))
        usage.grantBonus(old, "old-grant", 15, 1)
        usage.commit(segment("edge", "app.video", 2000, edge), DaySnapshot(edge))
        usage.commit(segment("new", "app.video", 3000), DaySnapshot(today))

        usage.prune(today)

        assertEquals(DaySnapshot(old), usage.loadDay(old))
        assertEquals(2000L, usage.loadDay(edge).usedMs)
        assertEquals(3000L, usage.loadDay(today).usedMs)
    }

    @Test
    fun `a date far ahead of the stored data removes nothing`() = runBlocking {
        usage.commit(segment("s1", "app.video", 1000), DaySnapshot(today, firedMilestonesMin = setOf(60)))
        usage.grantBonus(today, "r1", 15, 1)

        usage.prune(today.plusDays(40))

        val kept = usage.loadDay(today)
        assertEquals(1000L, kept.usedMs)
        assertEquals(setOf(60), kept.firedMilestonesMin)
        assertEquals(15 * 60_000L, kept.bonusMs)
    }

    @Test
    fun `only the newest diagnostic events are kept`() = runBlocking {
        repeat(RoomUsageStore.DIAG_KEEP + 5) { usage.addDiag(DiagKind.CLOCK_JUMP, it.toLong()) }
        val kept = db.usageDao().recentDiag(1000)
        assertEquals(RoomUsageStore.DIAG_KEEP, kept.size)
        assertEquals((RoomUsageStore.DIAG_KEEP + 4).toLong(), kept.maxOf { it.wallMs })
        assertEquals(5L, kept.minOf { it.wallMs })
    }

    private fun meta(key: String, days: Int) =
        CacheMeta(key, ScheduleFormat.CSV, "\"e1\"", "Mon, 28 Dec 2026 12:00:00 GMT", 99, days, "2026-12-28T19:00:00+07:00")

    private fun day(date: String, vararg morning: String, note: String? = null) = ScheduleDay(
        LocalDate.parse(date),
        mapOf(Period.MORNING to morning.toList(), Period.AFTERNOON to emptyList(), Period.EVENING to emptyList()),
        note,
    )

    @Test
    fun `a schedule is replaced as a whole and read back unchanged`() = runBlocking {
        val first = listOf(day("2026-12-29", "Toán", "Ngữ văn, \"đọc\"", note = "Mang thước"), day("2026-12-30"))
        schedule.replace(meta("k1", 2), first)
        assertEquals(meta("k1", 2), schedule.cacheMeta())
        assertEquals(first[0].note, schedule.day(first[0].date)?.note)
        assertEquals(listOf("Toán", "Ngữ văn, \"đọc\""), schedule.day(first[0].date)?.subjects(Period.MORNING))
        assertEquals(true, schedule.day(first[1].date)?.isDayOff)

        schedule.replace(meta("k2", 1), listOf(day("2027-01-04", "Vật lý")))
        assertEquals("k2", schedule.cacheMeta()?.sourceKey)
        assertNull(schedule.day(first[0].date))
        assertEquals(listOf("Vật lý"), schedule.day(LocalDate.parse("2027-01-04"))?.subjects(Period.MORNING))

        schedule.clear()
        assertNull(schedule.cacheMeta())
        assertNull(schedule.day(LocalDate.parse("2027-01-04")))
    }

    @Test
    fun `the sync status keeps its error code and arguments`() = runBlocking {
        assertNull(schedule.status())
        val failed = SyncStatus(
            sourceKey = "k1",
            lastCheckWallMs = 20,
            lastSuccessWallMs = 10,
            error = SyncError(SyncErrorKind.FORMAT, FormatProblem.DUPLICATE_PERIOD.name, listOf("2026-12-29", "Sáng"), 30),
            retryNotBeforeWallMs = 40,
        )
        schedule.putStatus(failed)
        assertEquals(failed.copy(error = failed.error?.copy(retryAfterSec = null)), schedule.status())

        val clean = SyncStatus("k1", 50, 50)
        schedule.putStatus(clean)
        assertEquals(clean, schedule.status())
    }
}
