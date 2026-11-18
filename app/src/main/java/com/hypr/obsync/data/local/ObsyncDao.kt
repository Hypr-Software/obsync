package com.hypr.obsync.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ObsyncDao {
    @Query("SELECT * FROM active_vault WHERE id = 1 LIMIT 1")
    fun observeActiveVault(): Flow<VaultEntity?>

    @Query("SELECT * FROM active_vault WHERE id = 1 LIMIT 1")
    suspend fun getActiveVault(): VaultEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVault(vault: VaultEntity)

    @Query("DELETE FROM active_vault")
    suspend fun clearActiveVault()

    @Query("SELECT * FROM sync_logs ORDER BY timestamp DESC LIMIT 100")
    fun observeSyncLogs(): Flow<List<SyncLogEntity>>

    @Insert
    suspend fun insertSyncLog(log: SyncLogEntity)

    @Query("DELETE FROM sync_logs WHERE id NOT IN (SELECT id FROM sync_logs ORDER BY timestamp DESC LIMIT :keep)")
    suspend fun pruneSyncLogs(keep: Int)

    @Query("DELETE FROM sync_logs")
    suspend fun clearSyncLogs()
}
