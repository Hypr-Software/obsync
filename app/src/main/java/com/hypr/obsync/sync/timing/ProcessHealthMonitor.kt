package com.hypr.obsync.sync.timing

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import java.util.concurrent.TimeUnit

data class ProcessKillSummary(
    val killCount: Int = 0,
    val primaryReason: String = "",
    val latestTimestampMs: Long = 0L,
)

/**
 * Inspects Android 12+ [ActivityManager.getHistoricalProcessExitReasons] on startup to detect
 * real OS/OEM background kills rather than guessing or nagging users unconditionally.
 */
class ProcessHealthMonitor(private val context: Context) {

    fun inspectRecentKills(
        nowMs: Long = System.currentTimeMillis(),
        lookbackWindowMs: Long = DEFAULT_LOOKBACK_MS,
    ): ProcessKillSummary {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return ProcessKillSummary()

        val exits = runCatching {
            am.getHistoricalProcessExitReasons(context.packageName, 0, MAX_EXIT_RECORDS)
        }.getOrDefault(emptyList())

        val cutoffMs = nowMs - lookbackWindowMs
        val osKills = exits.filter { info ->
            info.timestamp >= cutoffMs && isOsOrOemKillReason(info.reason)
        }
        if (osKills.isEmpty()) return ProcessKillSummary()

        val latest = osKills.maxByOrNull { it.timestamp }
        val dominantReason = osKills
            .groupingBy { it.reason }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
            ?: latest?.reason
            ?: ApplicationExitInfo.REASON_UNKNOWN

        return ProcessKillSummary(
            killCount = osKills.size,
            primaryReason = formatKillReason(dominantReason),
            latestTimestampMs = latest?.timestamp ?: 0L,
        )
    }

    companion object {
        private const val MAX_EXIT_RECORDS = 20
        val DEFAULT_LOOKBACK_MS: Long = TimeUnit.DAYS.toMillis(7)

        internal fun isOsOrOemKillReason(reason: Int): Boolean = when (reason) {
            ApplicationExitInfo.REASON_LOW_MEMORY,
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
            ApplicationExitInfo.REASON_FREEZER,
            ApplicationExitInfo.REASON_OTHER,
            ApplicationExitInfo.REASON_UNKNOWN,
            -> true

            else -> false
        }

        internal fun formatKillReason(reason: Int): String = when (reason) {
            ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "resource_limit"
            ApplicationExitInfo.REASON_FREEZER -> "app_freezer"
            ApplicationExitInfo.REASON_OTHER -> "system_policy"
            else -> "background_kill"
        }
    }
}
