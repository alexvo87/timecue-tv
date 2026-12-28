package com.timecue.tv.ui

import android.content.Context
import com.timecue.tv.R
import com.timecue.tv.parent.PinResult
import com.timecue.tv.schedule.FormatProblem
import com.timecue.tv.schedule.Period
import com.timecue.tv.schedule.ScheduleUrlValidator
import com.timecue.tv.schedule.SyncError
import com.timecue.tv.schedule.TomorrowView
import com.timecue.tv.usage.DiagKind
import com.timecue.tv.usage.FAMILY_ZONE
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

object Texts {

    fun duration(context: Context, ms: Long): String {
        val totalMinutes = (ms.coerceAtLeast(0) / 60_000).toInt()
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        val resources = context.resources
        val minutesText = resources.getQuantityString(R.plurals.duration_minutes, minutes, minutes)
        if (hours == 0) return minutesText
        val hoursText = resources.getQuantityString(R.plurals.duration_hours, hours, hours)
        if (minutes == 0) return hoursText
        return context.getString(R.string.duration_hours_minutes, hoursText, minutesText)
    }

    fun minutes(context: Context, minutes: Int): String = duration(context, minutes * 60_000L)

    fun wall(context: Context, wallMs: Long?): String {
        if (wallMs == null) return context.getString(R.string.time_none)
        return DateTimeFormatter.ofPattern(context.getString(R.string.pattern_date_time))
            .format(Instant.ofEpochMilli(wallMs).atZone(FAMILY_ZONE))
    }

    fun weekday(context: Context, day: DayOfWeek): String =
        context.resources.getStringArray(R.array.weekdays)[day.value - 1]

    fun dayLabel(context: Context, date: LocalDate): String = context.getString(
        R.string.day_label,
        weekday(context, date.dayOfWeek),
        DateTimeFormatter.ofPattern(context.getString(R.string.pattern_date)).format(date),
    )

    fun period(context: Context, period: Period): String = context.getString(period.labelRes)

    fun tomorrow(context: Context, view: TomorrowView): String {
        val savedCopy = context.getString(R.string.schedule_saved_copy)
        return when (view) {
            TomorrowView.NotConfigured -> context.getString(R.string.schedule_not_configured)
            TomorrowView.NeverLoaded -> context.getString(R.string.schedule_never_loaded)
            is TomorrowView.NoRecord -> listOfNotNull(
                context.getString(R.string.schedule_no_record),
                savedCopy.takeIf { view.savedCopy },
            ).joinToString("\n")
            is TomorrowView.Day -> {
                val day = view.day
                val separator = context.getString(R.string.list_separator)
                val body = if (day.isDayOff) listOf(context.getString(R.string.schedule_day_off))
                else Period.entries.filter { day.subjects(it).isNotEmpty() }.map {
                    context.getString(
                        R.string.schedule_period_line,
                        period(context, it),
                        day.subjects(it).joinToString(separator),
                    )
                }
                (
                    listOf(dayLabel(context, day.date)) + body + listOfNotNull(
                        day.note?.let { context.getString(R.string.schedule_note, it) },
                        savedCopy.takeIf { view.savedCopy },
                    )
                    ).joinToString("\n")
            }
        }
    }

    fun tomorrowWithHeading(context: Context, scheduleText: String): String =
        context.getString(R.string.schedule_with_heading, scheduleText)

    fun urlProblem(context: Context, problem: ScheduleUrlValidator.Problem): String =
        context.getString(problem.messageRes)

    fun syncError(context: Context, error: SyncError): String {
        val base = context.getString(error.kind.messageRes)
        val code = error.detailCode ?: return base
        val args = error.detailArgs.toTypedArray()
        val detailRes = FormatProblem.entries.firstOrNull { it.name == code }?.messageRes
            ?: ScheduleUrlValidator.Problem.entries.firstOrNull { it.name == code }?.messageRes
            ?: if (code == SyncError.HTTP_STATUS) R.string.error_http_status else return base
        return context.getString(R.string.error_with_detail, base, context.getString(detailRes, *args))
    }

    fun pin(context: Context, result: PinResult): String = when (result) {
        PinResult.Ok -> ""
        is PinResult.Wrong -> context.resources.getQuantityString(
            R.plurals.pin_wrong, result.attemptsLeft, result.attemptsLeft,
        )
        is PinResult.Locked -> {
            val seconds = ((result.remainingMs + 999) / 1000).toInt()
            context.resources.getQuantityString(R.plurals.pin_locked, seconds, seconds)
        }
        PinResult.InvalidFormat -> context.getString(R.string.pin_invalid_format)
    }

    fun diag(context: Context, kind: String): String {
        val res = when (runCatching { DiagKind.valueOf(kind) }.getOrNull()) {
            DiagKind.UNVERIFIED_GAP -> R.string.diag_kind_unverified_gap
            DiagKind.CLOCK_JUMP -> R.string.diag_kind_clock_jump
            DiagKind.OVERLAY_FAILED -> R.string.diag_kind_overlay_failed
            DiagKind.HOME_FAILED -> R.string.diag_kind_home_failed
            DiagKind.SERVICE_CONNECTED -> R.string.diag_kind_service_connected
            DiagKind.SERVICE_STOPPED -> R.string.diag_kind_service_stopped
            DiagKind.USAGE_ACCESS_MISSING -> R.string.diag_kind_usage_access_missing
            DiagKind.STORE_FAILED -> R.string.diag_kind_store_failed
            null -> return kind
        }
        return context.getString(res)
    }
}
