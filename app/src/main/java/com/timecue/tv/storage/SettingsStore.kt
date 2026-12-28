package com.timecue.tv.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.timecue.tv.parent.PinState
import com.timecue.tv.parent.PinStorage
import com.timecue.tv.schedule.FormatMode
import com.timecue.tv.schedule.SourceConfig
import com.timecue.tv.usage.UsageConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.DayOfWeek

val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsStore(private val store: DataStore<Preferences>) : PinStorage {
    val usageConfig: Flow<UsageConfig> = store.data.map(::readUsageConfig).distinctUntilChanged()
    val sourceConfig: Flow<SourceConfig> = store.data.map(::readSource).distinctUntilChanged()
    val setupDone: Flow<Boolean> = store.data.map { it[SETUP_DONE] ?: false }.distinctUntilChanged()

    suspend fun updateUsageConfig(transform: (UsageConfig) -> UsageConfig) {
        store.edit { prefs ->
            val next = transform(readUsageConfig(prefs))
            prefs[DAILY_LIMIT] = next.dailyLimitMin
            prefs[WEEKDAY_LIMITS] = next.weekdayLimitMin.entries
                .joinToString(";") { "${it.key.value}=${it.value}" }
            prefs[MILESTONES] = next.milestonesMin.joinToString(",")
            prefs[NEAR_END] = next.nearEndWarningMin
            prefs[TRACKED] = next.trackedPackages
        }
    }

    suspend fun setSource(url: String, mode: FormatMode): SourceConfig {
        var saved: SourceConfig? = null
        store.edit { prefs ->
            val next = SourceConfig(url.trim(), mode, (prefs[SOURCE_REVISION] ?: 0L) + 1)
            prefs[SOURCE_URL] = next.url
            prefs[SOURCE_MODE] = next.mode.name
            prefs[SOURCE_REVISION] = next.revision
            saved = next
        }
        return saved!!
    }

    suspend fun setSetupDone() {
        store.edit { it[SETUP_DONE] = true }
    }

    override suspend fun readPin(): PinState {
        val prefs = store.data.first()
        return PinState(
            saltHex = prefs[PIN_SALT],
            hashHex = prefs[PIN_HASH],
            iterations = prefs[PIN_ITERATIONS] ?: 0,
            failCount = prefs[PIN_FAILS] ?: 0,
            lockStartElapsedMs = prefs[PIN_LOCK_ELAPSED] ?: 0,
            lockUntilWallMs = prefs[PIN_LOCK_UNTIL] ?: 0,
            lockBootCount = prefs[PIN_LOCK_BOOT] ?: 0,
        )
    }

    override suspend fun writePin(state: PinState) {
        store.edit { prefs ->
            if (state.saltHex != null) prefs[PIN_SALT] = state.saltHex
            if (state.hashHex != null) prefs[PIN_HASH] = state.hashHex
            prefs[PIN_ITERATIONS] = state.iterations
            prefs[PIN_FAILS] = state.failCount
            prefs[PIN_LOCK_ELAPSED] = state.lockStartElapsedMs
            prefs[PIN_LOCK_UNTIL] = state.lockUntilWallMs
            prefs[PIN_LOCK_BOOT] = state.lockBootCount
        }
    }

    private fun readUsageConfig(prefs: Preferences): UsageConfig {
        val defaults = UsageConfig()
        return UsageConfig(
            dailyLimitMin = prefs[DAILY_LIMIT] ?: defaults.dailyLimitMin,
            weekdayLimitMin = prefs[WEEKDAY_LIMITS].orEmpty().split(';').mapNotNull { part ->
                val (day, minutes) = part.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
                val d = day.toIntOrNull()?.takeIf { it in 1..7 } ?: return@mapNotNull null
                DayOfWeek.of(d) to (minutes.toIntOrNull() ?: return@mapNotNull null)
            }.toMap(),
            milestonesMin = prefs[MILESTONES]?.split(',')?.mapNotNull { it.toIntOrNull() }
                ?: defaults.milestonesMin,
            nearEndWarningMin = prefs[NEAR_END] ?: defaults.nearEndWarningMin,
            trackedPackages = prefs[TRACKED] ?: emptySet(),
        )
    }

    private fun readSource(prefs: Preferences) = SourceConfig(
        url = prefs[SOURCE_URL].orEmpty(),
        mode = prefs[SOURCE_MODE]?.let { runCatching { FormatMode.valueOf(it) }.getOrNull() }
            ?: FormatMode.AUTO,
        revision = prefs[SOURCE_REVISION] ?: 0L,
    )

    private companion object {
        val DAILY_LIMIT = intPreferencesKey("daily_limit_min")
        val WEEKDAY_LIMITS = stringPreferencesKey("weekday_limits")
        val MILESTONES = stringPreferencesKey("milestones_min")
        val NEAR_END = intPreferencesKey("near_end_warning_min")
        val TRACKED = stringSetPreferencesKey("tracked_packages")
        val SOURCE_URL = stringPreferencesKey("source_url")
        val SOURCE_MODE = stringPreferencesKey("source_mode")
        val SOURCE_REVISION = longPreferencesKey("source_revision")
        val SETUP_DONE = booleanPreferencesKey("setup_done")
        val PIN_SALT = stringPreferencesKey("pin_salt")
        val PIN_HASH = stringPreferencesKey("pin_hash")
        val PIN_ITERATIONS = intPreferencesKey("pin_iterations")
        val PIN_FAILS = intPreferencesKey("pin_fail_count")
        val PIN_LOCK_ELAPSED = longPreferencesKey("pin_lock_start_elapsed")
        val PIN_LOCK_UNTIL = longPreferencesKey("pin_lock_until_wall")
        val PIN_LOCK_BOOT = intPreferencesKey("pin_lock_boot_count")
    }
}
