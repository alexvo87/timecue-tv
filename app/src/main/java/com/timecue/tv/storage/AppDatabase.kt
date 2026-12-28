package com.timecue.tv.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        SegmentEntity::class,
        DayStateEntity::class,
        BonusGrantEntity::class,
        DiagEntity::class,
        ScheduleCacheEntity::class,
        ScheduleDayEntity::class,
        SyncStatusEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun usageDao(): UsageDao
    abstract fun scheduleDao(): ScheduleDao

    companion object {
        val MIGRATIONS = emptyArray<androidx.room.migration.Migration>()

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "timecue.db")
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
