package com.timecue.tv.schedule

import androidx.annotation.StringRes
import com.timecue.tv.R
import java.net.URI
import java.net.URISyntaxException

object ScheduleUrlValidator {
    const val HOST = "raw.githubusercontent.com"

    enum class Problem(@StringRes val messageRes: Int) {
        EMPTY(R.string.url_empty),
        MALFORMED(R.string.url_malformed),
        NOT_HTTPS(R.string.url_not_https),
        GITHUB_PAGE(R.string.url_github_page),
        WRONG_HOST(R.string.url_wrong_host),
        HAS_PORT(R.string.url_has_port),
        HAS_USER_INFO(R.string.url_has_user_info),
        HAS_QUERY(R.string.url_has_query),
        HAS_FRAGMENT(R.string.url_has_fragment),
        EMPTY_PATH(R.string.url_empty_path),
    }

    fun problem(url: String): Problem? {
        val text = url.trim()
        if (text.isEmpty()) return Problem.EMPTY
        val uri = try {
            URI(text)
        } catch (e: URISyntaxException) {
            return Problem.MALFORMED
        }
        val host = uri.host?.lowercase() ?: return Problem.MALFORMED
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return if (host == "github.com") Problem.GITHUB_PAGE else Problem.NOT_HTTPS
        }
        if (host == "github.com" || host == "www.github.com") return Problem.GITHUB_PAGE
        if (host != HOST) return Problem.WRONG_HOST
        if (uri.rawUserInfo != null) return Problem.HAS_USER_INFO
        if (uri.port != -1 && uri.port != 443) return Problem.HAS_PORT
        if (uri.rawQuery != null) return Problem.HAS_QUERY
        if (uri.rawFragment != null) return Problem.HAS_FRAGMENT
        if (uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") return Problem.EMPTY_PATH
        return null
    }
}

object FormatDetector {
    fun detect(mode: FormatMode, urlPath: String, contentType: String?, text: String): ScheduleFormat {
        when (mode) {
            FormatMode.JSON -> return ScheduleFormat.JSON
            FormatMode.CSV -> return ScheduleFormat.CSV
            FormatMode.AUTO -> Unit
        }
        val path = urlPath.lowercase()
        if (path.endsWith(".json")) return ScheduleFormat.JSON
        if (path.endsWith(".csv")) return ScheduleFormat.CSV

        val type = mediaType(contentType)
        if (type == "application/json" || type == "text/json" || type.endsWith("+json")) return ScheduleFormat.JSON
        if (type == "text/csv" || type == "application/csv") return ScheduleFormat.CSV

        val body = text.trimStart()
        if (body.startsWith("{") || body.startsWith("[")) return ScheduleFormat.JSON
        val firstLine = body.lineSequence().firstOrNull().orEmpty().lowercase()
        if ("date" in firstLine && ',' in firstLine) return ScheduleFormat.CSV
        formatFail(FormatProblem.UNKNOWN_FORMAT)
    }

    fun looksLikeHtml(contentType: String?, text: String): Boolean {
        if (mediaType(contentType) == "text/html") return true
        val start = text.trimStart().take(64).lowercase()
        return start.startsWith("<!doctype html") || start.startsWith("<html")
    }

    private fun mediaType(contentType: String?): String =
        contentType.orEmpty().substringBefore(';').trim().lowercase()
}
