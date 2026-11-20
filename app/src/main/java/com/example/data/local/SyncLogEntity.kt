package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class SyncTrigger {
    CLONE,
    OBSIDIAN_OPEN,
    OBSIDIAN_EXIT,
    PERIODIC,
    REMOTE_UPDATE,
    MANUAL_PULL,
    MANUAL_PUSH,
    MANUAL_SYNC,
}

enum class SyncOutcome {
    CLONED,
    ALREADY_UP_TO_DATE,
    PULLED,
    PUSHED,
    CONFLICT_RESOLVED,
    FAILED,
}

@Entity(tableName = "sync_logs")
data class SyncLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val vaultName: String,
    val trigger: String,
    val outcome: String,
    val summary: String,
    val conflictFilesCsv: String = "",
    val rawOutput: String = "",
    val durationMs: Long = 0L,
    val timestamp: Long = System.currentTimeMillis(),
) {
    val triggerEnum: SyncTrigger
        get() = runCatching { SyncTrigger.valueOf(trigger) }.getOrDefault(SyncTrigger.MANUAL_SYNC)

    val outcomeEnum: SyncOutcome
        get() = runCatching { SyncOutcome.valueOf(outcome) }.getOrDefault(SyncOutcome.FAILED)

    val conflictFiles: List<String>
        get() = conflictFilesCsv.split("|").map { it.trim() }.filter { it.isNotEmpty() }
}
