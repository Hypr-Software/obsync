package com.hypr.obsync.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "app_switch_habits")
data class AppSwitchHabitEntity(
    @PrimaryKey val packageName: String,
    val bounceRateEwma: Double = 0.25,
    val switchCount: Int = 0,
    val returnCount: Int = 0,
    val lastSwitchTimestamp: Long = 0L,
)

@Entity(tableName = "timing_transitions")
data class TimingTransitionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestampMs: Long,
    val eventType: String,
    val packageName: String = "",
    val dirtyState: String = "",
    val posture: String = "",
    val actionTaken: String = "",
    val delayMs: Long = 0L,
)

@Entity(tableName = "timing_model_state")
data class TimingModelStateEntity(
    @PrimaryKey val id: Int = 1,
    val openHistogramCsv: String = "",
    val remoteCommitGapEwmaMs: Double = 0.0,
    val lastRemoteCommitSeenMs: Long = 0L,
    val etag304Skips: Int = 0,
    val fullFetches: Int = 0,
    val cleanExitsSkipped: Int = 0,
    val openSyncLatencyCount: Int = 0,
    val openSyncLatencyTotalMs: Long = 0L,
) {
    val avgOpenLatencyMs: Long
        get() = if (openSyncLatencyCount > 0) openSyncLatencyTotalMs / openSyncLatencyCount else 0L
}
