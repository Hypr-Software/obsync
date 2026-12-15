package com.hypr.obsync.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ObsyncDatabaseMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ObsyncDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migrate1To3_preservesVaultAndAddsTelemetryQueue() {
        helper.createDatabase(DB_FROM_V1, 1).apply {
            execSQL(
                "INSERT INTO active_vault (" +
                    "id, repoFullName, repoOwner, repoName, cloneUrl, defaultBranch, localPath, treeUri, " +
                    "autoSyncEnabled, lastSyncStatus, lastSyncMessage, lastSyncTimestamp, lastCommitSha, " +
                    "pendingChangesCount, lastErrorMessage" +
                    ") VALUES (" +
                    "1, 'octocat/vault', 'octocat', 'vault', 'https://github.com/octocat/vault.git', 'main', " +
                    "'/storage/vault', 'content://tree', 1, 'UP_TO_DATE', 'ok', 123, 'abc123', 0, ''" +
                    ")",
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(
            DB_FROM_V1,
            3,
            true,
            MIGRATION_1_2,
            MIGRATION_2_3,
        )
        try {
            migrated.query(
                "SELECT repoFullName, defaultBranch, lastCommitTimestamp, lastSyncStatus " +
                    "FROM active_vault WHERE id = 1",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("octocat/vault", cursor.getString(0))
                assertEquals("main", cursor.getString(1))
                assertEquals(0L, cursor.getLong(2))
                assertEquals("UP_TO_DATE", cursor.getString(3))
            }
            migrated.query("SELECT COUNT(*) FROM telemetry_queue").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        } finally {
            migrated.close()
        }
    }

    @Test
    fun migrate2To3_preservesVaultAndAddsTelemetryQueue() {
        helper.createDatabase(DB_FROM_V2, 2).apply {
            execSQL(
                "INSERT INTO active_vault (" +
                    "id, repoFullName, repoOwner, repoName, cloneUrl, defaultBranch, localPath, treeUri, " +
                    "autoSyncEnabled, lastSyncStatus, lastSyncMessage, lastSyncTimestamp, lastCommitSha, " +
                    "lastCommitTimestamp, pendingChangesCount, lastErrorMessage" +
                    ") VALUES (" +
                    "1, 'octocat/vault', 'octocat', 'vault', 'https://github.com/octocat/vault.git', 'main', " +
                    "'/storage/vault', 'content://tree', 1, 'SYNCED', 'ok', 456, 'def456', 789, 2, ''" +
                    ")",
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(DB_FROM_V2, 3, true, MIGRATION_2_3)
        try {
            migrated.query(
                "SELECT lastCommitTimestamp, pendingChangesCount FROM active_vault WHERE id = 1",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(789L, cursor.getLong(0))
                assertEquals(2, cursor.getInt(1))
            }
            migrated.query("SELECT COUNT(*) FROM telemetry_queue").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        } finally {
            migrated.close()
        }
    }

    private companion object {
        const val DB_FROM_V1 = "obsync-migration-v1.db"
        const val DB_FROM_V2 = "obsync-migration-v2.db"
    }
}
