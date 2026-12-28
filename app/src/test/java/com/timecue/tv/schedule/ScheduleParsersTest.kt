package com.timecue.tv.schedule

import com.timecue.tv.schedule.ScheduleUrlValidator.Problem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.time.LocalDate

private fun problemOf(block: () -> Unit): FormatProblem {
    try {
        block()
    } catch (e: ScheduleFormatException) {
        return e.problem
    }
    fail("expected a ScheduleFormatException")
    throw IllegalStateException()
}

class ScheduleParsersTest {

    private val standardJson = """
        {
          "schemaVersion": 1,
          "timezone": "Asia/Ho_Chi_Minh",
          "updatedAt": "2026-12-28T19:00:00+07:00",
          "schedule": [
            {
              "date": "2026-12-29",
              "morning": ["Toán", "Ngữ văn", "Tiếng Anh"],
              "afternoon": ["Vật lý", "Thể dục"],
              "note": "Mang theo thước kẻ"
            },
            {"date": "2026-12-30", "morning": [], "afternoon": [], "note": "Nghỉ học"}
          ]
        }
    """.trimIndent()

    private val legacyJson = """
        {
          "schedule": [
            {"date": "2026-12-29", "period": "Sáng", "subjects": ["Toán", "Ngữ văn", "Tiếng Anh"], "note": "Mang theo thước kẻ"},
            {"date": "2026-12-29", "period": "Chiều", "subjects": ["Vật lý", "Thể dục"]},
            {"date": "2026-12-30", "period": "Sáng", "subjects": [], "note": "Nghỉ học"}
          ]
        }
    """.trimIndent()

    private val csv = "date,period,subjects,note\r\n" +
        "2026-12-29,Sáng,\"Toán|Ngữ văn|Tiếng Anh\",\"Mang theo thước kẻ\"\r\n" +
        "2026-12-29,Chiều,\"Vật lý|Thể dục\",\n" +
        "2026-12-30,Sáng,,\"Nghỉ học\"\n"

    @Test
    fun `standard json, legacy json and csv give the same days`() {
        val standard = JsonScheduleParser.parse(standardJson)
        val legacy = JsonScheduleParser.parse(legacyJson)
        val fromCsv = CsvScheduleParser.parse(csv)

        assertEquals(standard.days.map { it.date to Period.entries.map(it::subjects) to it.note },
            legacy.days.map { it.date to Period.entries.map(it::subjects) to it.note })
        assertEquals(legacy.days.map { it.date to Period.entries.map(it::subjects) to it.note },
            fromCsv.days.map { it.date to Period.entries.map(it::subjects) to it.note })

        val first = standard.days[0]
        assertEquals(LocalDate.of(2026, 12, 29), first.date)
        assertEquals(listOf("Toán", "Ngữ văn", "Tiếng Anh"), first.subjects(Period.MORNING))
        assertEquals(listOf("Vật lý", "Thể dục"), first.subjects(Period.AFTERNOON))
        assertEquals(emptyList<String>(), first.subjects(Period.EVENING))
        assertEquals("Mang theo thước kẻ", first.note)
        assertTrue(standard.days[1].isDayOff)
        assertEquals("Nghỉ học", standard.days[1].note)
        assertEquals("2026-12-28T19:00:00+07:00", standard.updatedAt)
        assertNull(legacy.updatedAt)
    }

    @Test
    fun `the sample files in the repository are valid and hold the same schedule`() {
        val folder = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "samples") }
            .first { it.isDirectory }
        val json = ScheduleText.decode(File(folder, "schedule.json").readBytes())
        val csv = ScheduleText.decode(File(folder, "schedule.csv").readBytes())
        val fromJson = ScheduleText.parse(ScheduleFormat.JSON, json)
        val fromCsv = ScheduleText.parse(ScheduleFormat.CSV, csv)
        assertEquals(4, fromJson.days.size)
        assertEquals(
            fromJson.days.map { Triple(it.date, Period.entries.map(it::subjects), it.note) },
            fromCsv.days.map { Triple(it.date, Period.entries.map(it::subjects), it.note) },
        )
        assertTrue(fromJson.days.last().isDayOff)
    }

    @Test
    fun `csv keeps a bom-prefixed file, quoted commas and vietnamese marks`() {
        val bytes = ("\uFEFFdate,period,subjects,note\n" +
            "2026-12-29,  tối ,\"Mỹ thuật, vẽ|Âm nhạc\",\"Ghi chú, có dấu phẩy\"\n").toByteArray(Charsets.UTF_8)
        val day = CsvScheduleParser.parse(ScheduleText.decode(bytes)).days.single()
        assertEquals(listOf("Mỹ thuật, vẽ", "Âm nhạc"), day.subjects(Period.EVENING))
        assertEquals("Ghi chú, có dấu phẩy", day.note)
    }

    @Test
    fun `a decomposed period name is normalized`() {
        val decomposed = java.text.Normalizer.normalize("Chiều", java.text.Normalizer.Form.NFD)
        val text = "date,period,subjects\n2026-12-29,$decomposed,Toán\n"
        assertEquals(listOf("Toán"), CsvScheduleParser.parse(text).days.single().subjects(Period.AFTERNOON))
    }

    @Test
    fun `days come out in date order and subjects keep their order`() {
        val text = "date,period,subjects\n2026-12-30,Sáng,B|A\n2026-12-29,Tối,Z\n2026-12-29,Sáng,Y|X\n"
        val days = CsvScheduleParser.parse(text).days
        assertEquals(listOf("2026-12-29", "2026-12-30"), days.map { it.date.toString() })
        assertEquals(listOf("Y", "X"), days[0].subjects(Period.MORNING))
        assertEquals(listOf("B", "A"), days[1].subjects(Period.MORNING))
    }

    @Test
    fun `an empty schedule is valid`() {
        assertEquals(0, JsonScheduleParser.parse("""{"schedule": []}""").days.size)
    }

    @Test
    fun `unknown fields are ignored and saigon is the same zone`() {
        val text = """{"timezone":"Asia/Saigon","extra":{"a":1},"schedule":[{"date":"2026-12-29","teacher":"x"}]}"""
        assertTrue(JsonScheduleParser.parse(text).days.single().isDayOff)
    }

    @Test
    fun `json errors are reported by kind`() {
        fun json(body: String) = problemOf { JsonScheduleParser.parse(body) }
        assertEquals(FormatProblem.JSON_SYNTAX, json("{"))
        assertEquals(FormatProblem.JSON_NOT_OBJECT, json("[]"))
        assertEquals(FormatProblem.SCHEMA_VERSION, json("""{"schemaVersion":2,"schedule":[]}"""))
        assertEquals(FormatProblem.SCHEMA_VERSION, json("""{"schemaVersion":"1","schedule":[]}"""))
        assertEquals(FormatProblem.TIMEZONE_MISMATCH, json("""{"timezone":"Asia/Tokyo","schedule":[]}"""))
        assertEquals(FormatProblem.TIMEZONE_INVALID, json("""{"timezone":"Nowhere/City","schedule":[]}"""))
        assertEquals(FormatProblem.UPDATED_AT, json("""{"updatedAt":"2026-12-28 19:00","schedule":[]}"""))
        assertEquals(FormatProblem.SCHEDULE_NOT_ARRAY, json("""{"schedule":{}}"""))
        assertEquals(FormatProblem.SCHEDULE_NOT_ARRAY, json("""{}"""))
        assertEquals(FormatProblem.RECORD_NOT_OBJECT, json("""{"schedule":["x"]}"""))
        assertEquals(FormatProblem.FIELD_MISSING, json("""{"schedule":[{"morning":[]}]}"""))
        assertEquals(FormatProblem.FIELD_NOT_STRING, json("""{"schedule":[{"date":20261229}]}"""))
        assertEquals(FormatProblem.FIELD_NOT_ARRAY, json("""{"schedule":[{"date":"2026-12-29","morning":"Toán"}]}"""))
        assertEquals(FormatProblem.FIELD_ITEM_NOT_STRING, json("""{"schedule":[{"date":"2026-12-29","morning":[1]}]}"""))
        assertEquals(FormatProblem.FIELD_NOT_STRING, json("""{"schedule":[{"date":"2026-12-29","note":5}]}"""))
        assertEquals(FormatProblem.DUPLICATE_DATE, json("""{"schedule":[{"date":"2026-12-29"},{"date":"2026-12-29"}]}"""))
        assertEquals(
            FormatProblem.FILE_MIXED,
            json("""{"schedule":[{"date":"2026-12-29","morning":[]},{"date":"2026-12-30","period":"Sáng","subjects":[]}]}"""),
        )
        assertEquals(
            FormatProblem.RECORD_MIXED,
            json("""{"schedule":[{"date":"2026-12-29","morning":[],"period":"Sáng"}]}"""),
        )
    }

    @Test
    fun `shared rules reject bad dates, duplicates, empty names and conflicts`() {
        fun csvProblem(rows: String) = problemOf { CsvScheduleParser.parse("date,period,subjects,note\n$rows") }
        assertEquals(FormatProblem.DATE_SHAPE, csvProblem("29/12/2026,Sáng,Toán,\n"))
        assertEquals(FormatProblem.DATE_NOT_EXIST, csvProblem("2026-02-30,Sáng,Toán,\n"))
        assertEquals(FormatProblem.INVALID_PERIOD, csvProblem("2026-12-29,Trưa,Toán,\n"))
        assertEquals(FormatProblem.DUPLICATE_PERIOD, csvProblem("2026-12-29,Sáng,Toán,\n2026-12-29,Sáng,Văn,\n"))
        assertEquals(FormatProblem.EMPTY_SUBJECT, csvProblem("2026-12-29,Sáng,Toán||Văn,\n"))
        assertEquals(FormatProblem.NOTE_CONFLICT, csvProblem("2026-12-29,Sáng,Toán,A\n2026-12-29,Chiều,Văn,B\n"))
        assertEquals(FormatProblem.CSV_HEADER_COLUMNS, problemOf { CsvScheduleParser.parse("date,subjects\n") })
        assertEquals(FormatProblem.CSV_NO_HEADER, problemOf { CsvScheduleParser.parse("") })
        assertEquals(FormatProblem.NOT_UTF8, problemOf { ScheduleText.decode(byteArrayOf(0xC3.toByte(), 0x28)) })
    }

    @Test
    fun `the same note on two rows of a day is not a conflict`() {
        val text = "date,period,subjects,note\n2026-12-29,Sáng,Toán,A\n2026-12-29,Chiều,Văn,A\n"
        assertEquals("A", CsvScheduleParser.parse(text).days.single().note)
    }

    @Test
    fun `limits on subjects, lengths and days are enforced`() {
        val thirteen = (1..13).joinToString("|") { "M$it" }
        val longName = "x".repeat(81)
        val longNote = "y".repeat(201)
        fun csvProblem(row: String) = problemOf { CsvScheduleParser.parse("date,period,subjects,note\n$row\n") }
        assertEquals(FormatProblem.TOO_MANY_SUBJECTS, csvProblem("2026-12-29,Sáng,$thirteen,"))
        assertEquals(FormatProblem.SUBJECT_TOO_LONG, csvProblem("2026-12-29,Sáng,$longName,"))
        assertEquals(FormatProblem.NOTE_TOO_LONG, csvProblem("2026-12-29,Sáng,Toán,$longNote"))

        val start = LocalDate.of(2026, 1, 1)
        fun days(count: Int) = (0 until count).joinToString(",") { """{"date":"${start.plusDays(it.toLong())}"}""" }
        assertEquals(366, JsonScheduleParser.parse("""{"schedule":[${days(366)}]}""").days.size)
        assertEquals(FormatProblem.TOO_MANY_DAYS, problemOf { JsonScheduleParser.parse("""{"schedule":[${days(367)}]}""") })
    }
}

class ScheduleUrlValidatorTest {

    @Test
    fun `a plain raw github url is accepted`() {
        assertNull(ScheduleUrlValidator.problem("https://raw.githubusercontent.com/owner/repo/main/schedule.json"))
        assertNull(ScheduleUrlValidator.problem("  https://raw.githubusercontent.com:443/owner/repo/main/schedule.csv "))
    }

    @Test
    fun `everything else is rejected with its reason`() {
        val cases = mapOf(
            "" to Problem.EMPTY,
            "not a url" to Problem.MALFORMED,
            "http://raw.githubusercontent.com/o/r/main/s.json" to Problem.NOT_HTTPS,
            "https://github.com/o/r/blob/main/s.json" to Problem.GITHUB_PAGE,
            "https://example.com/s.json" to Problem.WRONG_HOST,
            "https://raw.githubusercontent.com.evil.test/o/r/main/s.json" to Problem.WRONG_HOST,
            "https://raw.githubusercontent.com:8443/o/r/main/s.json" to Problem.HAS_PORT,
            "https://user@raw.githubusercontent.com/o/r/main/s.json" to Problem.HAS_USER_INFO,
            "https://raw.githubusercontent.com/o/r/main/s.json?token=1" to Problem.HAS_QUERY,
            "https://raw.githubusercontent.com/o/r/main/s.json#x" to Problem.HAS_FRAGMENT,
            "https://raw.githubusercontent.com/" to Problem.EMPTY_PATH,
            "https://raw.githubusercontent.com" to Problem.EMPTY_PATH,
        )
        for ((url, expected) in cases) assertEquals(url, expected, ScheduleUrlValidator.problem(url))
    }
}

class FormatDetectorTest {

    @Test
    fun `a chosen format always wins`() {
        assertEquals(ScheduleFormat.CSV, FormatDetector.detect(FormatMode.CSV, "/a.json", "application/json", "{}"))
        assertEquals(ScheduleFormat.JSON, FormatDetector.detect(FormatMode.JSON, "/a.csv", "text/csv", "date,period"))
    }

    @Test
    fun `automatic mode uses extension, then content type, then the content`() {
        fun auto(path: String, type: String?, body: String) = FormatDetector.detect(FormatMode.AUTO, path, type, body)
        assertEquals(ScheduleFormat.CSV, auto("/o/r/main/schedule.CSV", "application/json", "{}"))
        assertEquals(ScheduleFormat.JSON, auto("/o/r/main/schedule", "application/json; charset=utf-8", "date,period"))
        assertEquals(ScheduleFormat.CSV, auto("/o/r/main/schedule", "text/csv", "{}"))
        assertEquals(ScheduleFormat.JSON, auto("/o/r/main/schedule", "text/plain; charset=utf-8", "  {\"schedule\":[]}"))
        assertEquals(ScheduleFormat.CSV, auto("/o/r/main/schedule", "text/plain", "date,period,subjects\n"))
        assertEquals(FormatProblem.UNKNOWN_FORMAT, problemOf { auto("/o/r/main/schedule", "text/plain", "hello") })
    }

    @Test
    fun `html is recognised by type or by content`() {
        assertTrue(FormatDetector.looksLikeHtml("text/html; charset=utf-8", ""))
        assertTrue(FormatDetector.looksLikeHtml("text/plain", "\n<!DOCTYPE html><html>"))
        assertTrue(!FormatDetector.looksLikeHtml("text/plain", "{}"))
    }
}
