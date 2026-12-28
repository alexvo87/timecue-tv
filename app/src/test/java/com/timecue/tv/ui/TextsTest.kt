package com.timecue.tv.ui

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.timecue.tv.parent.PinResult
import com.timecue.tv.schedule.FormatProblem
import com.timecue.tv.schedule.Period
import com.timecue.tv.schedule.ScheduleDay
import com.timecue.tv.schedule.ScheduleUrlValidator
import com.timecue.tv.schedule.SyncError
import com.timecue.tv.schedule.SyncErrorKind
import com.timecue.tv.schedule.TomorrowView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29])
class TextsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun day(morning: List<String>, afternoon: List<String>, note: String?) = ScheduleDay(
        LocalDate.of(2026, 12, 29),
        mapOf(Period.MORNING to morning, Period.AFTERNOON to afternoon, Period.EVENING to emptyList()),
        note,
    )

    @Test
    fun `tomorrow's schedule lists the day, its periods and the note`() {
        val view = TomorrowView.Day(
            day(listOf("Toán", "Ngữ văn", "Tiếng Anh"), listOf("Vật lý", "Thể dục"), "Mang theo thước kẻ"),
            savedCopy = false,
        )
        assertEquals(
            "Thứ Ba, 29/12/2026\nSáng: Toán, Ngữ văn, Tiếng Anh\nChiều: Vật lý, Thể dục\nGhi chú: Mang theo thước kẻ",
            Texts.tomorrow(context, view),
        )
    }

    @Test
    fun `each schedule state has its own wording`() {
        assertEquals("Chưa cấu hình nguồn lịch", Texts.tomorrow(context, TomorrowView.NotConfigured))
        assertEquals("Chưa tải được lịch", Texts.tomorrow(context, TomorrowView.NeverLoaded))
        assertEquals("Chưa có lịch ngày mai", Texts.tomorrow(context, TomorrowView.NoRecord(savedCopy = false)))
        assertEquals(
            "Chưa có lịch ngày mai\n(Lịch đã lưu)",
            Texts.tomorrow(context, TomorrowView.NoRecord(savedCopy = true)),
        )
        assertEquals(
            "Thứ Ba, 29/12/2026\nNghỉ học\nGhi chú: Nghỉ Tết\n(Lịch đã lưu)",
            Texts.tomorrow(context, TomorrowView.Day(day(emptyList(), emptyList(), "Nghỉ Tết"), savedCopy = true)),
        )
    }

    @Test
    fun `durations read as hours and minutes`() {
        assertEquals("0 phút", Texts.duration(context, 0))
        assertEquals("59 phút", Texts.duration(context, 59 * 60_000L + 59_000))
        assertEquals("1 giờ", Texts.duration(context, 60 * 60_000L))
        assertEquals("2 giờ 5 phút", Texts.minutes(context, 125))
    }

    @Test
    fun `every problem, error and pin result has a message with its details filled in`() {
        for (problem in ScheduleUrlValidator.Problem.entries) {
            assertTrue(Texts.urlProblem(context, problem).isNotBlank())
        }
        for (kind in SyncErrorKind.entries) {
            assertTrue(Texts.syncError(context, SyncError(kind)).isNotBlank())
        }
        for (problem in FormatProblem.entries) {
            val text = Texts.syncError(context, SyncError(SyncErrorKind.FORMAT, problem.name, listOf("A1", "B2")))
            assertTrue(problem.name, text.isNotBlank() && '%' !in text)
        }
        val duplicate = Texts.syncError(
            context,
            SyncError(SyncErrorKind.FORMAT, FormatProblem.DUPLICATE_PERIOD.name, listOf("2026-12-29", "Sáng")),
        )
        assertTrue(duplicate, "2026-12-29" in duplicate && "Sáng" in duplicate)
        val server = Texts.syncError(context, SyncError(SyncErrorKind.SERVER, SyncError.HTTP_STATUS, listOf("503")))
        assertTrue(server, "503" in server)

        assertEquals("Sai PIN. Còn 3 lần thử.", Texts.pin(context, PinResult.Wrong(3)))
        assertEquals("Nhập sai quá 5 lần. Thử lại sau 41 giây.", Texts.pin(context, PinResult.Locked(40_001)))
        assertEquals("PIN phải gồm 4 đến 8 chữ số.", Texts.pin(context, PinResult.InvalidFormat))
    }
}
