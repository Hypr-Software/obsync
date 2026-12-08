package com.hypr.obsync.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ConflictSnapshotDao {
    @Query("SELECT * FROM conflict_snapshots ORDER BY createdAtMs DESC, id DESC LIMIT 200")
    fun observeAll(): Flow<List<ConflictSnapshotEntity>>

    @Query("SELECT * FROM conflict_snapshots WHERE status = 'NEEDS_REVIEW' ORDER BY createdAtMs DESC, id DESC")
    fun observePendingReview(): Flow<List<ConflictSnapshotEntity>>

    @Query("SELECT * FROM conflict_snapshots WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ConflictSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ConflictSnapshotEntity): Long

    @Query(
        """
        UPDATE conflict_snapshots
        SET status = :status,
            strategyLabel = :strategyLabel,
            summary = :summary,
            resolvedContent = :resolvedContent,
            resolvedAtMs = :resolvedAtMs,
            canUndo = :canUndo
        WHERE id = :id
        """,
    )
    suspend fun updateResolution(
        id: Long,
        status: String,
        strategyLabel: String,
        summary: String,
        resolvedContent: String,
        resolvedAtMs: Long,
        canUndo: Boolean,
    )

    @Query(
        """
        UPDATE conflict_snapshots
        SET status = :status,
            summary = :summary,
            undoneAtMs = :undoneAtMs,
            canUndo = 0
        WHERE id = :id
        """,
    )
    suspend fun markUndone(
        id: Long,
        status: String,
        summary: String,
        undoneAtMs: Long,
    )

    @Query("DELETE FROM conflict_snapshots WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM conflict_snapshots")
    suspend fun clearAll()
}
