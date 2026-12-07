package com.hypr.obsync.sync.timing

import com.hypr.obsync.data.local.AppSwitchHabitEntity
import com.hypr.obsync.data.local.TimingModelStateEntity
import com.hypr.obsync.data.local.TimingRepository
import com.hypr.obsync.data.local.TimingTransitionEntity
import com.hypr.obsync.data.prefs.TimingPreset
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.roundToLong

data class TimingModelSnapshot(
    val habitsByPackage: Map<String, AppSwitchHabitEntity> = emptyMap(),
    val openHistogram: IntArray = IntArray(AdaptiveTimingMath.HISTOGRAM_SLOTS),
    val remoteCommitGapEwmaMs: Double = 0.0,
    val lastRemoteCommitSeenMs: Long = 0L,
    val etag304Skips: Int = 0,
    val fullFetches: Int = 0,
    val cleanExitsSkipped: Int = 0,
    val openSyncLatencyCount: Int = 0,
    val openSyncLatencyTotalMs: Long = 0L,
) {
    val totalOpensRecorded: Int
        get() = openHistogram.sum()

    val learnedAppsCount: Int
        get() = habitsByPackage.values.count { it.switchCount >= 1 }

    val avgOpenLatencyMs: Long
        get() = if (openSyncLatencyCount > 0) openSyncLatencyTotalMs / openSyncLatencyCount else 0L

    fun bounceRateFor(packageName: String): Double {
        val habit = habitsByPackage[packageName] ?: return AdaptiveTimingMath.BETA_PRIOR_MEAN
        return AdaptiveTimingMath.smoothedBounceRate(
            ewma = habit.bounceRateEwma,
            sampleCount = habit.switchCount,
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TimingModelSnapshot) return false
        return habitsByPackage == other.habitsByPackage &&
            openHistogram.contentEquals(other.openHistogram) &&
            remoteCommitGapEwmaMs == other.remoteCommitGapEwmaMs &&
            lastRemoteCommitSeenMs == other.lastRemoteCommitSeenMs &&
            etag304Skips == other.etag304Skips &&
            fullFetches == other.fullFetches &&
            cleanExitsSkipped == other.cleanExitsSkipped &&
            openSyncLatencyCount == other.openSyncLatencyCount &&
            openSyncLatencyTotalMs == other.openSyncLatencyTotalMs
    }

    override fun hashCode(): Int {
        var result = habitsByPackage.hashCode()
        result = 31 * result + openHistogram.contentHashCode()
        result = 31 * result + remoteCommitGapEwmaMs.hashCode()
        result = 31 * result + lastRemoteCommitSeenMs.hashCode()
        result = 31 * result + etag304Skips
        result = 31 * result + fullFetches
        result = 31 * result + cleanExitsSkipped
        result = 31 * result + openSyncLatencyCount
        result = 31 * result + openSyncLatencyTotalMs.hashCode()
        return result
    }
}

/**
 * Pure Kotlin math helpers for Beta-smoothed EWMA bounce-back prediction,
 * 48-slot open-time histograms, and remote commit gap freshness TTLs.
 */
object AdaptiveTimingMath {
    const val HISTOGRAM_SLOTS = 48 // 30-minute buckets across 24 hours
    const val BETA_PRIOR_ALPHA = 1.0
    const val BETA_PRIOR_BETA = 3.0
    const val BETA_PRIOR_STRENGTH = BETA_PRIOR_ALPHA + BETA_PRIOR_BETA
    const val BETA_PRIOR_MEAN = BETA_PRIOR_ALPHA / BETA_PRIOR_STRENGTH // 0.25

    const val BOUNCE_EWMA_ALPHA = 0.30
    const val COMMIT_GAP_EWMA_ALPHA = 0.35

    private const val HOT_TTL_MS = 20_000L
    private const val NORMAL_MIN_TTL_MS = 120_000L
    private const val NORMAL_MAX_TTL_MS = 300_000L
    private const val IDLE_TTL_MS = 600_000L

    private const val HOT_COMMIT_GAP_MS = 10 * 60_000L
    private const val NORMAL_COMMIT_GAP_MS = 60 * 60_000L

    fun updateBounceEwma(prevEwma: Double, returnedWithin60s: Boolean): Double {
        val sample = if (returnedWithin60s) 1.0 else 0.0
        return (BOUNCE_EWMA_ALPHA * sample + (1.0 - BOUNCE_EWMA_ALPHA) * prevEwma)
            .coerceIn(0.0, 1.0)
    }

    /**
     * Blends the observed EWMA with a Beta(1, 3) prior so a single switch to a brand-new app
     * does not overreact, while repeated copy-paste trips smoothly raise the grace window.
     */
    fun smoothedBounceRate(ewma: Double, sampleCount: Int): Double {
        val n = sampleCount.coerceAtLeast(0).toDouble()
        val blended = (BETA_PRIOR_STRENGTH * BETA_PRIOR_MEAN + n * ewma.coerceIn(0.0, 1.0)) /
            (BETA_PRIOR_STRENGTH + n)
        return blended.coerceIn(0.0, 1.0)
    }

    fun computeAppSwitchGraceMs(
        bounceRate: Double,
        preset: TimingPreset,
    ): Long {
        val (minMs, maxMs) = when (preset) {
            TimingPreset.ECO -> 12_000L to 45_000L
            TimingPreset.BALANCED -> 8_000L to 35_000L
            TimingPreset.INSTANT -> 2_000L to 12_000L
        }
        val clamped = bounceRate.coerceIn(0.0, 1.0)
        return (minMs + (maxMs - minMs) * clamped).roundToLong()
    }

    fun updateCommitGapEwma(prevGapMs: Double, observedGapMs: Long): Double {
        if (observedGapMs <= 0L) return prevGapMs
        val clampedGap = observedGapMs.coerceIn(30_000L, 24 * 60 * 60_000L).toDouble()
        return if (prevGapMs <= 0.0) {
            clampedGap
        } else {
            COMMIT_GAP_EWMA_ALPHA * clampedGap + (1.0 - COMMIT_GAP_EWMA_ALPHA) * prevGapMs
        }
    }

    fun computeOpenFreshnessTtlMs(
        remoteCommitGapEwmaMs: Double,
        preset: TimingPreset,
    ): Long {
        val baseTtl = when {
            remoteCommitGapEwmaMs <= 0.0 -> NORMAL_MIN_TTL_MS

            remoteCommitGapEwmaMs <= HOT_COMMIT_GAP_MS -> HOT_TTL_MS

            remoteCommitGapEwmaMs <= NORMAL_COMMIT_GAP_MS -> {
                val t = (remoteCommitGapEwmaMs - HOT_COMMIT_GAP_MS) /
                    (NORMAL_COMMIT_GAP_MS - HOT_COMMIT_GAP_MS)
                (NORMAL_MIN_TTL_MS + (NORMAL_MAX_TTL_MS - NORMAL_MIN_TTL_MS) * t).roundToLong()
            }

            else -> IDLE_TTL_MS
        }
        val multiplier = when (preset) {
            TimingPreset.ECO -> 1.5
            TimingPreset.BALANCED -> 1.0
            TimingPreset.INSTANT -> 0.5
        }
        return (baseTtl * multiplier).roundToLong().coerceAtLeast(10_000L)
    }

    fun slotForTimestamp(
        timestampMs: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Int {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = timestampMs }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        return (hour * 2 + if (minute >= 30) 1 else 0).coerceIn(0, HISTOGRAM_SLOTS - 1)
    }

    fun isActiveWindow(
        histogram: IntArray,
        timestampMs: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Boolean {
        val total = histogram.sum()
        // Cold start: allow prefetching until we learn the user's open schedule.
        if (total < 3) return true
        if (histogram.size != HISTOGRAM_SLOTS) return true
        val slot = slotForTimestamp(timestampMs, timeZone)
        val prev = (slot + HISTOGRAM_SLOTS - 1) % HISTOGRAM_SLOTS
        val next = (slot + 1) % HISTOGRAM_SLOTS
        val windowCount = histogram[prev] + histogram[slot] + histogram[next]
        return windowCount > 0
    }

    fun activeWindowSummary(histogram: IntArray): String {
        val total = histogram.sum()
        if (total == 0 || histogram.size != HISTOGRAM_SLOTS) return ""
        val peakSlot = histogram.indices.maxByOrNull { histogram[it] } ?: return ""
        if (histogram[peakSlot] <= 0) return ""
        val startHour = peakSlot / 2
        val startMin = if (peakSlot % 2 == 0) "00" else "30"
        val endSlot = (peakSlot + 2) % HISTOGRAM_SLOTS
        val endHour = endSlot / 2
        val endMin = if (endSlot % 2 == 0) "00" else "30"
        return "%02d:%s–%02d:%s".format(startHour, startMin, endHour, endMin)
    }

    fun parseHistogram(csv: String): IntArray {
        val arr = IntArray(HISTOGRAM_SLOTS)
        if (csv.isBlank()) return arr
        val parts = csv.split(',')
        for (i in 0 until minOf(parts.size, HISTOGRAM_SLOTS)) {
            arr[i] = parts[i].trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
        }
        return arr
    }

    fun serializeHistogram(histogram: IntArray): String =
        histogram.joinToString(",")
}

/**
 * Coordinates in-memory reads for low-latency watcher decisions with durable Room persistence.
 */
class AdaptiveTimingStore(
    private val repository: TimingRepository,
) {
    private val mutex = Mutex()

    @Volatile
    private var cachedSnapshot = TimingModelSnapshot()

    fun currentSnapshot(): TimingModelSnapshot = cachedSnapshot

    suspend fun hydrate(): TimingModelSnapshot = mutex.withLock {
        val habits = runCatching { repository.getAllHabits() }.getOrDefault(emptyList())
        val state = runCatching { repository.getModelState() }.getOrNull() ?: TimingModelStateEntity()
        val snap = TimingModelSnapshot(
            habitsByPackage = habits.associateBy { it.packageName },
            openHistogram = AdaptiveTimingMath.parseHistogram(state.openHistogramCsv),
            remoteCommitGapEwmaMs = state.remoteCommitGapEwmaMs,
            lastRemoteCommitSeenMs = state.lastRemoteCommitSeenMs,
            etag304Skips = state.etag304Skips,
            fullFetches = state.fullFetches,
            cleanExitsSkipped = state.cleanExitsSkipped,
            openSyncLatencyCount = state.openSyncLatencyCount,
            openSyncLatencyTotalMs = state.openSyncLatencyTotalMs,
        )
        cachedSnapshot = snap
        snap
    }

    suspend fun recordAppSwitchObservation(
        packageName: String,
        returnedWithin60s: Boolean,
        timestampMs: Long = System.currentTimeMillis(),
    ) = mutex.withLock {
        if (packageName.isBlank()) return@withLock
        val existing = cachedSnapshot.habitsByPackage[packageName]
            ?: AppSwitchHabitEntity(packageName = packageName)
        val updated = existing.copy(
            bounceRateEwma = AdaptiveTimingMath.updateBounceEwma(
                prevEwma = existing.bounceRateEwma,
                returnedWithin60s = returnedWithin60s,
            ),
            switchCount = existing.switchCount + 1,
            returnCount = existing.returnCount + if (returnedWithin60s) 1 else 0,
            lastSwitchTimestamp = timestampMs,
        )
        cachedSnapshot = cachedSnapshot.copy(
            habitsByPackage = cachedSnapshot.habitsByPackage + (packageName to updated),
        )
        runCatching { repository.upsertHabit(updated) }
    }

    suspend fun recordObsidianOpen(timestampMs: Long = System.currentTimeMillis()) = mutex.withLock {
        val nextHist = cachedSnapshot.openHistogram.copyOf()
        val slot = AdaptiveTimingMath.slotForTimestamp(timestampMs)
        nextHist[slot] = nextHist[slot] + 1
        cachedSnapshot = cachedSnapshot.copy(openHistogram = nextHist)
        persistModelStateLocked()
    }

    suspend fun recordRemoteCommitSeen(timestampMs: Long = System.currentTimeMillis()) = mutex.withLock {
        val prevSeen = cachedSnapshot.lastRemoteCommitSeenMs
        val nextGap = if (prevSeen in 1 until timestampMs) {
            AdaptiveTimingMath.updateCommitGapEwma(cachedSnapshot.remoteCommitGapEwmaMs, timestampMs - prevSeen)
        } else {
            cachedSnapshot.remoteCommitGapEwmaMs
        }
        cachedSnapshot = cachedSnapshot.copy(
            remoteCommitGapEwmaMs = nextGap,
            lastRemoteCommitSeenMs = timestampMs,
        )
        persistModelStateLocked()
    }

    suspend fun recordEtag304Skip() = mutex.withLock {
        cachedSnapshot = cachedSnapshot.copy(etag304Skips = cachedSnapshot.etag304Skips + 1)
        persistModelStateLocked()
    }

    suspend fun recordFullFetch() = mutex.withLock {
        cachedSnapshot = cachedSnapshot.copy(fullFetches = cachedSnapshot.fullFetches + 1)
        persistModelStateLocked()
    }

    suspend fun recordCleanExitSkipped() = mutex.withLock {
        cachedSnapshot = cachedSnapshot.copy(cleanExitsSkipped = cachedSnapshot.cleanExitsSkipped + 1)
        persistModelStateLocked()
    }

    suspend fun recordOpenSyncLatency(latencyMs: Long) = mutex.withLock {
        if (latencyMs < 0L) return@withLock
        cachedSnapshot = cachedSnapshot.copy(
            openSyncLatencyCount = cachedSnapshot.openSyncLatencyCount + 1,
            openSyncLatencyTotalMs = cachedSnapshot.openSyncLatencyTotalMs + latencyMs,
        )
        persistModelStateLocked()
    }

    suspend fun recordTransition(
        eventType: String,
        packageName: String = "",
        dirtyState: String = "",
        posture: String = "",
        actionTaken: String = "",
        delayMs: Long = 0L,
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        runCatching {
            repository.recordTransition(
                TimingTransitionEntity(
                    timestampMs = timestampMs,
                    eventType = eventType,
                    packageName = packageName,
                    dirtyState = dirtyState,
                    posture = posture,
                    actionTaken = actionTaken,
                    delayMs = delayMs,
                ),
            )
        }
    }

    private suspend fun persistModelStateLocked() {
        val snap = cachedSnapshot
        runCatching {
            repository.upsertModelState(
                TimingModelStateEntity(
                    id = 1,
                    openHistogramCsv = AdaptiveTimingMath.serializeHistogram(snap.openHistogram),
                    remoteCommitGapEwmaMs = snap.remoteCommitGapEwmaMs,
                    lastRemoteCommitSeenMs = snap.lastRemoteCommitSeenMs,
                    etag304Skips = snap.etag304Skips,
                    fullFetches = snap.fullFetches,
                    cleanExitsSkipped = snap.cleanExitsSkipped,
                    openSyncLatencyCount = snap.openSyncLatencyCount,
                    openSyncLatencyTotalMs = snap.openSyncLatencyTotalMs,
                ),
            )
        }
    }
}
