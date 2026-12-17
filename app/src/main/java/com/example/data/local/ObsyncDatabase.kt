package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE active_vault ADD COLUMN lastCommitTimestamp INTEGER NOT NULL DEFAULT 0")
    }
}

internal val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS telemetry_queue (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                createdAtMs INTEGER NOT NULL,
                dtUtc TEXT NOT NULL,
                level TEXT NOT NULL,
                eventType TEXT NOT NULL,
                message TEXT NOT NULL,
                codeLocation TEXT NOT NULL DEFAULT '',
                stackTrace TEXT NOT NULL DEFAULT '',
                contextJson TEXT NOT NULL DEFAULT '{}',
                retryCount INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
    }
}

@Database(
    entities = [VaultEntity::class, SyncLogEntity::class, TelemetryEventEntity::class],
    version = 3,
    exportSchema = true,
)
abstract class ObsyncDatabase : RoomDatabase() {
    abstract fun obsyncDao(): ObsyncDao
    abstract fun telemetryDao(): TelemetryDao

    companion object {
        @Volatile
        private var instance: ObsyncDatabase? = null

        fun getInstance(context: Context): ObsyncDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                ObsyncDatabase::class.java,
                "obsync.db",
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .fallbackToDestructiveMigration(dropAllTables = false)
                .build()
                .also { instance = it }
        }
    }
}
