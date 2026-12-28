package com.timecue.tv.usage

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process

class UsageStatsSource(private val context: Context) {
    private val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager

    private var resumedPkg: String? = null
    private var resumedClass: String? = null
    private var resumedAtMs = 0L
    private var pausedAtMs: Long? = null
    private var queriedUntilMs = 0L

    @Volatile
    var screenOffSinceMs: Long? = null
        private set

    fun hasAccess(): Boolean = hasAccess(context)

    fun poll(nowWallMs: Long): ForegroundResolver.UsageEvidence? {
        if (!hasAccess()) {
            queriedUntilMs = 0
            return null
        }
        val from = if (queriedUntilMs == 0L) nowWallMs - FIRST_LOOKBACK_MS else queriedUntilMs - OVERLAP_MS
        val events = try {
            manager.queryEvents(from, nowWallMs + 1000)
        } catch (e: RuntimeException) {
            return null
        } ?: return null
        val event = UsageEvents.Event()
        while (events.getNextEvent(event)) {
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    resumedPkg = event.packageName
                    resumedClass = event.className
                    resumedAtMs = event.timeStamp
                    pausedAtMs = null
                }
                UsageEvents.Event.ACTIVITY_PAUSED ->
                    if (event.packageName == resumedPkg && event.className == resumedClass &&
                        event.timeStamp >= resumedAtMs
                    ) {
                        pausedAtMs = event.timeStamp
                    }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> screenOffSinceMs = event.timeStamp
                UsageEvents.Event.SCREEN_INTERACTIVE -> screenOffSinceMs = null
            }
        }
        queriedUntilMs = nowWallMs
        val pkg = resumedPkg ?: return null
        val paused = pausedAtMs
        return ForegroundResolver.UsageEvidence(pkg, paused ?: resumedAtMs, pausedSince = paused != null)
    }

    companion object {
        private const val FIRST_LOOKBACK_MS = 12 * 3600_000L
        private const val OVERLAP_MS = 2_000L

        fun hasAccess(context: Context): Boolean {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
            return mode == AppOpsManager.MODE_ALLOWED
        }
    }
}
