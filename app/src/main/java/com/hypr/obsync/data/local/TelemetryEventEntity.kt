package com.hypr.obsync.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "telemetry_queue")
data class TelemetryEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val createdAtMs: Long,
    val dtUtc: String,
    val level: String,
    val eventType: String,
    val message: String,
    val codeLocation: String = "",
    val stackTrace: String = "",
    val contextJson: String = "{}",
    val retryCount: Int = 0,
)
