package com.timecue.tv.schedule

import androidx.annotation.StringRes
import com.timecue.tv.R
import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeParseException

enum class Period(val token: String, @StringRes val labelRes: Int) {
    MORNING("Sáng", R.string.period_morning),
    AFTERNOON("Chiều", R.string.period_afternoon),
    EVENING("Tối", R.string.period_evening);

    companion object {
        fun fromToken(text: String): Period? {
            val key = Normalizer.normalize(text.trim(), Normalizer.Form.NFC).lowercase()
            return entries.firstOrNull { it.token.lowercase() == key }
        }
    }
}

data class ScheduleDay(
    val date: LocalDate,
    val periods: Map<Period, List<String>>,
    val note: String?,
) {
    fun subjects(period: Period): List<String> = periods[period].orEmpty()

    val isDayOff: Boolean get() = Period.entries.all { subjects(it).isEmpty() }
}

data class ParsedSchedule(val days: List<ScheduleDay>, val updatedAt: String? = null)

enum class ScheduleFormat { JSON, CSV }

enum class FormatMode(@StringRes val labelRes: Int) {
    AUTO(R.string.format_auto),
    JSON(R.string.format_json),
    CSV(R.string.format_csv),
}

data class SourceConfig(val url: String, val mode: FormatMode, val revision: Long) {
    val configured: Boolean get() = url.isNotBlank()
    val sourceKey: String get() = "$revision|${mode.name}|$url"
}

enum class FormatProblem(@StringRes val messageRes: Int) {
    NOT_UTF8(R.string.problem_not_utf8),
    UNKNOWN_FORMAT(R.string.problem_unknown_format),
    DATE_SHAPE(R.string.problem_date_shape),
    DATE_NOT_EXIST(R.string.problem_date_not_exist),
    DUPLICATE_DATE(R.string.problem_duplicate_date),
    DUPLICATE_PERIOD(R.string.problem_duplicate_period),
    INVALID_PERIOD(R.string.problem_invalid_period),
    NOTE_CONFLICT(R.string.problem_note_conflict),
    TOO_MANY_DAYS(R.string.problem_too_many_days),
    TOO_MANY_SUBJECTS(R.string.problem_too_many_subjects),
    EMPTY_SUBJECT(R.string.problem_empty_subject),
    SUBJECT_TOO_LONG(R.string.problem_subject_too_long),
    NOTE_TOO_LONG(R.string.problem_note_too_long),
    JSON_SYNTAX(R.string.problem_json_syntax),
    JSON_NOT_OBJECT(R.string.problem_json_not_object),
    SCHEMA_VERSION(R.string.problem_schema_version),
    SCHEMA_VERSION_TYPE(R.string.problem_schema_version_type),
    TIMEZONE_INVALID(R.string.problem_timezone_invalid),
    TIMEZONE_MISMATCH(R.string.problem_timezone_mismatch),
    UPDATED_AT(R.string.problem_updated_at),
    SCHEDULE_NOT_ARRAY(R.string.problem_schedule_not_array),
    RECORD_NOT_OBJECT(R.string.problem_record_not_object),
    RECORD_MIXED(R.string.problem_record_mixed),
    FILE_MIXED(R.string.problem_file_mixed),
    FIELD_MISSING(R.string.problem_field_missing),
    FIELD_NOT_STRING(R.string.problem_field_not_string),
    FIELD_NOT_ARRAY(R.string.problem_field_not_array),
    FIELD_ITEM_NOT_STRING(R.string.problem_field_item_not_string),
    CSV_SYNTAX(R.string.problem_csv_syntax),
    CSV_NO_HEADER(R.string.problem_csv_no_header),
    CSV_HEADER_COLUMNS(R.string.problem_csv_header_columns),
}

class ScheduleFormatException(
    val problem: FormatProblem,
    val args: List<String> = emptyList(),
) : Exception(problem.name)

internal fun formatFail(problem: FormatProblem, vararg args: Any): Nothing =
    throw ScheduleFormatException(problem, args.map { it.toString() })

object ScheduleLimits {
    const val MAX_BYTES = 512 * 1024
    const val MAX_DAYS = 366
    const val MAX_SUBJECTS_PER_PERIOD = 12
    const val MAX_SUBJECT_LENGTH = 80
    const val MAX_NOTE_LENGTH = 200
}

class ScheduleBuilder {
    private val days = sortedMapOf<LocalDate, MutableMap<Period, List<String>>>()
    private val notes = mutableMapOf<LocalDate, String>()
    private val wholeDays = mutableSetOf<LocalDate>()

    fun addDay(
        dateText: String,
        morning: List<String>,
        afternoon: List<String>,
        evening: List<String>,
        note: String?,
    ) {
        val date = parseDate(dateText)
        if (date in days) formatFail(FormatProblem.DUPLICATE_DATE, dateText)
        wholeDays += date
        days[date] = mutableMapOf(
            Period.MORNING to cleanSubjects(morning, dateText),
            Period.AFTERNOON to cleanSubjects(afternoon, dateText),
            Period.EVENING to cleanSubjects(evening, dateText),
        )
        cleanNote(note, dateText)?.let { notes[date] = it }
    }

    fun addPeriod(dateText: String, periodText: String, subjects: List<String>, note: String?) {
        val date = parseDate(dateText)
        val period = Period.fromToken(periodText)
            ?: formatFail(FormatProblem.INVALID_PERIOD, periodText, dateText)
        val day = days.getOrPut(date) { mutableMapOf() }
        if (date in wholeDays || period in day) formatFail(FormatProblem.DUPLICATE_PERIOD, dateText, period.token)
        day[period] = cleanSubjects(subjects, dateText)
        val cleaned = cleanNote(note, dateText) ?: return
        val existing = notes[date]
        if (existing != null && existing != cleaned) formatFail(FormatProblem.NOTE_CONFLICT, dateText)
        notes[date] = cleaned
    }

    fun build(updatedAt: String?): ParsedSchedule {
        if (days.size > ScheduleLimits.MAX_DAYS) {
            formatFail(FormatProblem.TOO_MANY_DAYS, days.size, ScheduleLimits.MAX_DAYS)
        }
        return ParsedSchedule(
            days = days.map { (date, periods) -> ScheduleDay(date, periods.toMap(), notes[date]) },
            updatedAt = updatedAt,
        )
    }

    private fun parseDate(text: String): LocalDate {
        if (!DATE_SHAPE.matches(text)) formatFail(FormatProblem.DATE_SHAPE, text)
        return try {
            LocalDate.parse(text)
        } catch (e: DateTimeParseException) {
            formatFail(FormatProblem.DATE_NOT_EXIST, text)
        }
    }

    private fun cleanSubjects(subjects: List<String>, dateText: String): List<String> {
        if (subjects.size > ScheduleLimits.MAX_SUBJECTS_PER_PERIOD) {
            formatFail(FormatProblem.TOO_MANY_SUBJECTS, dateText, ScheduleLimits.MAX_SUBJECTS_PER_PERIOD)
        }
        return subjects.map { raw ->
            val name = raw.trim()
            if (name.isEmpty()) formatFail(FormatProblem.EMPTY_SUBJECT, dateText)
            if (name.codePointCount(0, name.length) > ScheduleLimits.MAX_SUBJECT_LENGTH) {
                formatFail(FormatProblem.SUBJECT_TOO_LONG, dateText, ScheduleLimits.MAX_SUBJECT_LENGTH)
            }
            name
        }
    }

    private fun cleanNote(note: String?, dateText: String): String? {
        val text = note?.trim().orEmpty()
        if (text.isEmpty()) return null
        if (text.codePointCount(0, text.length) > ScheduleLimits.MAX_NOTE_LENGTH) {
            formatFail(FormatProblem.NOTE_TOO_LONG, dateText, ScheduleLimits.MAX_NOTE_LENGTH)
        }
        return text
    }

    private companion object {
        val DATE_SHAPE = Regex("""\d{4}-\d{2}-\d{2}""")
    }
}
