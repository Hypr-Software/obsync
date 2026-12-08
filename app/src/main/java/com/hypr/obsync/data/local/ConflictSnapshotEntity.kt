package com.hypr.obsync.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.hypr.obsync.engine.ConflictResolutionStatus
import com.hypr.obsync.engine.ConflictSource
import com.hypr.obsync.engine.ConflictType

@Entity(tableName = "conflict_snapshots")
data class ConflictSnapshotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: String = ConflictSource.VAULT.name,
    val filePath: String,
    val secondaryPath: String = "",
    val vaultRootPath: String = "",
    val documentUri: String = "",
    val conflictType: String = ConflictType.MODIFY_OVERLAP.name,
    val status: String = ConflictResolutionStatus.NEEDS_REVIEW.name,
    val strategyLabel: String = "",
    val summary: String = "",
    val baseContent: String = "",
    val currentContent: String = "",
    val incomingContent: String = "",
    val resolvedContent: String = "",
    val isBinary: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
    val resolvedAtMs: Long = 0L,
    val undoneAtMs: Long = 0L,
    val canUndo: Boolean = true,
) {
    val conflictTypeEnum: ConflictType
        get() = runCatching { ConflictType.valueOf(conflictType) }
            .getOrDefault(ConflictType.MODIFY_OVERLAP)

    val statusEnum: ConflictResolutionStatus
        get() = runCatching { ConflictResolutionStatus.valueOf(status) }
            .getOrDefault(ConflictResolutionStatus.NEEDS_REVIEW)

    val sourceEnum: ConflictSource
        get() = runCatching { ConflictSource.valueOf(source) }
            .getOrDefault(ConflictSource.VAULT)
}
