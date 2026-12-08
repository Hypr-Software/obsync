package com.hypr.obsync.data.local

import kotlinx.coroutines.flow.Flow

interface ConflictSnapshotRepository {
    val allSnapshots: Flow<List<ConflictSnapshotEntity>>
    val pendingReview: Flow<List<ConflictSnapshotEntity>>

    suspend fun getById(id: Long): ConflictSnapshotEntity?
    suspend fun recordSnapshot(snapshot: ConflictSnapshotEntity): Long
    suspend fun markResolved(
        id: Long,
        strategyLabel: String,
        summary: String,
        resolvedContent: String,
    )
    suspend fun markUndone(id: Long, status: String, summary: String)
    suspend fun deleteById(id: Long)
    suspend fun clearAll()
}

class RoomConflictSnapshotRepository(
    private val dao: ConflictSnapshotDao,
) : ConflictSnapshotRepository {
    override val allSnapshots: Flow<List<ConflictSnapshotEntity>> = dao.observeAll()
    override val pendingReview: Flow<List<ConflictSnapshotEntity>> = dao.observePendingReview()

    override suspend fun getById(id: Long): ConflictSnapshotEntity? = dao.getById(id)

    override suspend fun recordSnapshot(snapshot: ConflictSnapshotEntity): Long = dao.insert(snapshot)

    override suspend fun markResolved(
        id: Long,
        strategyLabel: String,
        summary: String,
        resolvedContent: String,
    ) {
        dao.updateResolution(
            id = id,
            status = "MANUALLY_RESOLVED",
            strategyLabel = strategyLabel,
            summary = summary,
            resolvedContent = resolvedContent,
            resolvedAtMs = System.currentTimeMillis(),
            canUndo = true,
        )
    }

    override suspend fun markUndone(id: Long, status: String, summary: String) {
        dao.markUndone(
            id = id,
            status = status,
            summary = summary,
            undoneAtMs = System.currentTimeMillis(),
        )
    }

    override suspend fun deleteById(id: Long) = dao.deleteById(id)

    override suspend fun clearAll() = dao.clearAll()
}
