package com.timecue.tv.storage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
abstract class UsageDao {
    @Query("SELECT pkg, SUM(durationMs) AS totalMs FROM usage_segment WHERE date = :date GROUP BY pkg")
    abstract suspend fun totalsFor(date: String): List<PkgTotal>

    @Query("SELECT pkg, SUM(durationMs) AS totalMs FROM usage_segment WHERE date = :date GROUP BY pkg")
    abstract fun totalsFlow(date: String): Flow<List<PkgTotal>>

    @Query(
        "SELECT date, pkg, SUM(durationMs) AS totalMs FROM usage_segment " +
            "WHERE date >= :fromDate AND date <= :toDate GROUP BY date, pkg ORDER BY date",
    )
    abstract suspend fun totalsBetween(fromDate: String, toDate: String): List<DayPkgTotal>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertSegmentIfNew(segment: SegmentEntity): Long

    @Query("UPDATE usage_segment SET durationMs = MAX(durationMs, :durationMs) WHERE id = :id")
    abstract suspend fun raiseSegmentDuration(id: String, durationMs: Long)

    @Query("SELECT MAX(date) FROM (SELECT date FROM usage_segment UNION ALL SELECT date FROM day_state)")
    abstract suspend fun newestDate(): String?

    @Query("SELECT * FROM day_state WHERE date = :date")
    abstract suspend fun dayState(date: String): DayStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun putDayState(state: DayStateEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertBonus(grant: BonusGrantEntity): Long

    @Query("SELECT COALESCE(SUM(minutes), 0) FROM bonus_grant WHERE date = :date")
    abstract suspend fun bonusMinutes(date: String): Int

    @Query("SELECT COALESCE(SUM(minutes), 0) FROM bonus_grant WHERE date = :date")
    abstract fun bonusMinutesFlow(date: String): Flow<Int>

    @Transaction
    open suspend fun commit(segment: SegmentEntity?, state: DayStateEntity) {
        if (segment != null) {
            insertSegmentIfNew(segment)
            raiseSegmentDuration(segment.id, segment.durationMs)
        }
        putDayState(state)
    }

    @Transaction
    open suspend fun grantBonus(grant: BonusGrantEntity): Int {
        insertBonus(grant)
        return bonusMinutes(grant.date)
    }

    @Query("DELETE FROM usage_segment WHERE date < :cutoff")
    abstract suspend fun deleteSegmentsBefore(cutoff: String)

    @Query("DELETE FROM day_state WHERE date < :cutoff")
    abstract suspend fun deleteDayStatesBefore(cutoff: String)

    @Query("DELETE FROM bonus_grant WHERE date < :cutoff")
    abstract suspend fun deleteBonusBefore(cutoff: String)

    @Transaction
    open suspend fun pruneBefore(cutoff: String) {
        deleteSegmentsBefore(cutoff)
        deleteDayStatesBefore(cutoff)
        deleteBonusBefore(cutoff)
    }

    @Insert
    abstract suspend fun insertDiag(event: DiagEntity)

    @Query("DELETE FROM diag_event WHERE id NOT IN (SELECT id FROM diag_event ORDER BY id DESC LIMIT :keep)")
    abstract suspend fun trimDiag(keep: Int)

    @Query("SELECT * FROM diag_event ORDER BY id DESC LIMIT :limit")
    abstract suspend fun recentDiag(limit: Int): List<DiagEntity>
}

@Dao
abstract class ScheduleDao {
    @Query("SELECT * FROM schedule_cache WHERE id = 1")
    abstract suspend fun cache(): ScheduleCacheEntity?

    @Query("SELECT * FROM schedule_cache WHERE id = 1")
    abstract fun cacheFlow(): Flow<ScheduleCacheEntity?>

    @Query("SELECT * FROM schedule_day WHERE date = :date")
    abstract suspend fun day(date: String): ScheduleDayEntity?

    @Query("SELECT * FROM sync_status WHERE id = 1")
    abstract suspend fun status(): SyncStatusEntity?

    @Query("SELECT * FROM sync_status WHERE id = 1")
    abstract fun statusFlow(): Flow<SyncStatusEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun putStatus(status: SyncStatusEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun putCache(cache: ScheduleCacheEntity)

    @Insert
    abstract suspend fun insertDays(days: List<ScheduleDayEntity>)

    @Query("DELETE FROM schedule_day")
    abstract suspend fun deleteDays()

    @Query("DELETE FROM schedule_cache")
    abstract suspend fun deleteCache()

    @Transaction
    open suspend fun replaceSchedule(cache: ScheduleCacheEntity, days: List<ScheduleDayEntity>) {
        deleteDays()
        insertDays(days)
        putCache(cache)
    }

    @Transaction
    open suspend fun clearSchedule() {
        deleteDays()
        deleteCache()
    }
}
