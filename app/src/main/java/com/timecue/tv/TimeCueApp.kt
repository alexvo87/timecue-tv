package com.timecue.tv

import android.app.Application
import android.os.SystemClock
import android.provider.Settings
import com.timecue.tv.parent.AdminSession
import com.timecue.tv.parent.PinManager
import com.timecue.tv.schedule.ScheduleFetcher
import com.timecue.tv.schedule.ScheduleRepository
import com.timecue.tv.schedule.ScheduleSyncWorker
import com.timecue.tv.schedule.UrlConnectionTransport
import com.timecue.tv.storage.AppDatabase
import com.timecue.tv.storage.RoomScheduleStore
import com.timecue.tv.storage.RoomUsageStore
import com.timecue.tv.storage.SettingsStore
import com.timecue.tv.storage.settingsDataStore
import com.timecue.tv.usage.Clock
import com.timecue.tv.usage.MonitorState
import com.timecue.tv.usage.SystemClockSource
import com.timecue.tv.usage.TodayUsage
import com.timecue.tv.usage.UsageStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first

class TimeCueApp : Application() {
    val graph: AppGraph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        ScheduleSyncWorker.ensurePeriodic(this)
    }
}

class AppGraph(app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val clock: Clock = SystemClockSource
    val database: AppDatabase by lazy { AppDatabase.create(app) }
    val settings = SettingsStore(app.settingsDataStore)
    val usageStore: UsageStore by lazy { RoomUsageStore(database.usageDao()) }
    val monitor = MonitorState()
    val adminSession = AdminSession { SystemClock.elapsedRealtime() }

    val pinManager = PinManager(settings, clock) {
        Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)
    }

    val scheduleRepository: ScheduleRepository by lazy {
        ScheduleRepository(
            store = RoomScheduleStore(database.scheduleDao()),
            fetcher = ScheduleFetcher(UrlConnectionTransport()),
            currentSource = { settings.sourceConfig.first() },
            saveSourceConfig = settings::setSource,
            wallNow = System::currentTimeMillis,
            io = Dispatchers.IO,
        )
    }

    suspend fun todayUsage(): TodayUsage {
        val today = clock.now().date()
        monitor.live.value?.takeIf { it.date == today }?.let { return it }
        val config = settings.usageConfig.first()
        val day = usageStore.loadDay(today)
        return TodayUsage(
            date = today,
            usedMsByPkg = day.usedMsByPkg,
            baseLimitMs = config.baseLimitMs(today),
            bonusMs = day.bonusMs,
        )
    }
}

val android.content.Context.graph: AppGraph
    get() = (applicationContext as TimeCueApp).graph
