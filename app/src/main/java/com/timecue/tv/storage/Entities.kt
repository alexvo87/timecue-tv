package com.timecue.tv.storage

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "usage_segment", indices = [Index("date")])
data class SegmentEntity(
    @PrimaryKey val id: String,
    val date: String,
    val pkg: String,
    val startWallMs: Long,
    val durationMs: Long,
)

@Entity(tableName = "day_state")
data class DayStateEntity(
    @PrimaryKey val date: String,
    val firedMilestones: String,
    val nearEndFiredBudgetMs: Long?,
)

@Entity(tableName = "bonus_grant", indices = [Index("date")])
data class BonusGrantEntity(
    @PrimaryKey val requestId: String,
    val date: String,
    val minutes: Int,
    val grantedWallMs: Long,
)

@Entity(tableName = "diag_event")
data class DiagEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val wallMs: Long,
    val kind: String,
)

@Entity(tableName = "schedule_cache")
data class ScheduleCacheEntity(
    @PrimaryKey val id: Int = 1,
    val sourceKey: String,
    val format: String,
    val etag: String?,
    val lastModified: String?,
    val fetchedWallMs: Long,
    val dayCount: Int,
    val updatedAt: String?,
)

@Entity(tableName = "schedule_day")
data class ScheduleDayEntity(
    @PrimaryKey val date: String,
    val morning: String,
    val afternoon: String,
    val evening: String,
    val note: String?,
)

@Entity(tableName = "sync_status")
data class SyncStatusEntity(
    @PrimaryKey val id: Int = 1,
    val sourceKey: String,
    val lastCheckWallMs: Long?,
    val lastSuccessWallMs: Long?,
    val errorKind: String?,
    val errorDetail: String?,
    val retryNotBeforeWallMs: Long?,
)

data class PkgTotal(val pkg: String, val totalMs: Long)

data class DayPkgTotal(val date: String, val pkg: String, val totalMs: Long)
