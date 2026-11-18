package com.hypr.obsync.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class VaultSyncStatus {
    IDLE,
    CLONING,
    SYNCING,
    UP_TO_DATE,
    SYNCED,
    CONFLICT_RESOLVED,
    ERROR,
}

@Entity(tableName = "active_vault")
data class VaultEntity(
    @PrimaryKey val id: Int = 1,
    val repoFullName: String,
    val repoOwner: String,
    val repoName: String,
    val cloneUrl: String,
    val defaultBranch: String,
    val localPath: String,
    val treeUri: String,
    val autoSyncEnabled: Boolean = true,
    val lastSyncStatus: String = VaultSyncStatus.IDLE.name,
    val lastSyncMessage: String = "",
    val lastSyncTimestamp: Long = 0L,
    val lastCommitSha: String = "",
    val lastCommitTimestamp: Long = 0L,
    val pendingChangesCount: Int = 0,
    val lastErrorMessage: String = "",
    val hasUnpushedCommits: Boolean = false,
) {
    val statusEnum: VaultSyncStatus
        get() = runCatching { VaultSyncStatus.valueOf(lastSyncStatus) }
            .getOrDefault(VaultSyncStatus.IDLE)
}
