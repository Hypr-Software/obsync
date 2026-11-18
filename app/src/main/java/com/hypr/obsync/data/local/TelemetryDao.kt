package com.hypr.obsync.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface TelemetryDao {
    @Insert
    suspend fun insert(event: TelemetryEventEntity): Long

    @Query("SELECT * FROM telemetry_queue ORDER BY id ASC LIMIT :limit")
    suspend fun getBatch(limit: Int = 50): List<TelemetryEventEntity>

    @Query("DELETE FROM telemetry_queue WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("UPDATE telemetry_queue SET retryCount = retryCount + 1 WHERE id IN (:ids)")
    suspend fun incrementRetryCount(ids: List<Long>)

    @Query("SELECT COUNT(*) FROM telemetry_queue")
    suspend fun count(): Int

    @Query("DELETE FROM telemetry_queue WHERE id IN (SELECT id FROM telemetry_queue ORDER BY id ASC LIMIT :excess)")
    suspend fun pruneOldest(excess: Int)
}
