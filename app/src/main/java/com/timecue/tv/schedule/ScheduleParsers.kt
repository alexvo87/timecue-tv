package com.timecue.tv.schedule

import com.timecue.tv.usage.FAMILY_ZONE
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import org.apache.commons.csv.CSVFormat
import java.io.IOException
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

object ScheduleText {
    fun decode(bytes: ByteArray): String {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            formatFail(FormatProblem.NOT_UTF8)
        }
        return text.removePrefix("\uFEFF")
    }

    fun parse(format: ScheduleFormat, text: String): ParsedSchedule = when (format) {
        ScheduleFormat.JSON -> JsonScheduleParser.parse(text)
        ScheduleFormat.CSV -> CsvScheduleParser.parse(text)
    }
}

object JsonScheduleParser {
    fun parse(text: String): ParsedSchedule {
        val root = try {
            Json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            formatFail(FormatProblem.JSON_SYNTAX)
        }
        if (root !is JsonObject) formatFail(FormatProblem.JSON_NOT_OBJECT)

        when (val version = root.optional("schemaVersion")) {
            null -> Unit
            is JsonPrimitive ->
                if (version.isString || version.intOrNull != 1) {
                    formatFail(FormatProblem.SCHEMA_VERSION, version.content)
                }
            else -> formatFail(FormatProblem.SCHEMA_VERSION_TYPE)
        }
        root.optionalString("timezone")?.let { zone ->
            val rules = try {
                ZoneId.of(zone).rules
            } catch (e: Exception) {
                formatFail(FormatProblem.TIMEZONE_INVALID, zone)
            }
            if (rules != FAMILY_ZONE.rules) formatFail(FormatProblem.TIMEZONE_MISMATCH)
        }
        val updatedAt = root.optionalString("updatedAt")?.also {
            try {
                OffsetDateTime.parse(it)
            } catch (e: DateTimeParseException) {
                formatFail(FormatProblem.UPDATED_AT)
            }
        }

        val records = root["schedule"] as? JsonArray ?: formatFail(FormatProblem.SCHEDULE_NOT_ARRAY)
        val builder = ScheduleBuilder()
        var legacy: Boolean? = null
        for (record in records) {
            if (record !is JsonObject) formatFail(FormatProblem.RECORD_NOT_OBJECT)
            val isLegacy = "period" in record || "subjects" in record
            val isStandard = DAY_FIELDS.any { it in record }
            if (isLegacy && isStandard) formatFail(FormatProblem.RECORD_MIXED)
            val fileIsLegacy = legacy ?: isLegacy.also { legacy = it }
            if (isLegacy != fileIsLegacy) formatFail(FormatProblem.FILE_MIXED)

            val date = record.requiredString("date")
            val note = record.optionalString("note")
            if (isLegacy) {
                builder.addPeriod(date, record.requiredString("period"), record.stringList("subjects"), note)
            } else {
                builder.addDay(
                    date,
                    record.stringList("morning"),
                    record.stringList("afternoon"),
                    record.stringList("evening"),
                    note,
                )
            }
        }
        return builder.build(updatedAt)
    }

    private val DAY_FIELDS = listOf("morning", "afternoon", "evening")

    private fun JsonObject.optional(name: String): JsonElement? = this[name].takeUnless { it is JsonNull }

    private fun JsonObject.optionalString(name: String): String? {
        val value = optional(name) ?: return null
        if (value !is JsonPrimitive || !value.isString) formatFail(FormatProblem.FIELD_NOT_STRING, name)
        return value.content
    }

    private fun JsonObject.requiredString(name: String): String =
        optionalString(name) ?: formatFail(FormatProblem.FIELD_MISSING, name)

    private fun JsonObject.stringList(name: String): List<String> {
        val value = optional(name) ?: return emptyList()
        if (value !is JsonArray) formatFail(FormatProblem.FIELD_NOT_ARRAY, name)
        return value.map {
            if (it !is JsonPrimitive || !it.isString) formatFail(FormatProblem.FIELD_ITEM_NOT_STRING, name)
            it.content
        }
    }
}

object CsvScheduleParser {
    fun parse(text: String): ParsedSchedule {
        val rows = try {
            CSVFormat.DEFAULT.builder().setIgnoreEmptyLines(true).build()
                .parse(StringReader(text)).use { it.records }
        } catch (e: IOException) {
            formatFail(FormatProblem.CSV_SYNTAX)
        } catch (e: RuntimeException) {
            formatFail(FormatProblem.CSV_SYNTAX)
        }
        if (rows.isEmpty()) formatFail(FormatProblem.CSV_NO_HEADER)

        val header = rows.first().toList().map { it.trim().lowercase() }
        val dateCol = header.indexOf("date")
        val periodCol = header.indexOf("period")
        val subjectsCol = header.indexOf("subjects")
        val noteCol = header.indexOf("note")
        if (dateCol < 0 || periodCol < 0 || subjectsCol < 0) formatFail(FormatProblem.CSV_HEADER_COLUMNS)

        val builder = ScheduleBuilder()
        for (row in rows.drop(1)) {
            val cell = { index: Int -> if (index in 0 until row.size()) row[index] else "" }
            val subjectsText = cell(subjectsCol)
            val subjects = if (subjectsText.isBlank()) emptyList() else subjectsText.split('|')
            builder.addPeriod(cell(dateCol).trim(), cell(periodCol), subjects, cell(noteCol))
        }
        return builder.build(updatedAt = null)
    }
}
