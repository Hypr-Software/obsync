package com.hypr.obsync.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        VaultEntity::class,
        SyncLogEntity::class,
        TelemetryEventEntity::class,
        AppSwitchHabitEntity::class,
        TimingTransitionEntity::class,
        TimingModelStateEntity::class,
        ConflictSnapshotEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class ObsyncDatabase : RoomDatabase() {
    abstract fun obsyncDao(): ObsyncDao
    abstract fun telemetryDao(): TelemetryDao
    abstract fun timingDao(): TimingDao
    abstract fun conflictSnapshotDao(): ConflictSnapshotDao

    companion object {
        @Volatile
        private var instance: ObsyncDatabase? = null

        fun getInstance(context: Context): ObsyncDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                ObsyncDatabase::class.java,
                "obsync.db",
            )
                .addMigrations(*ObsyncDatabaseMigrations.ALL)
                .build()
                .also { instance = it }
        }
    }
}
