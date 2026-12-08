package com.hypr.obsync.sync.timing

import com.hypr.obsync.data.prefs.TimingPreset

data class SyncDecisionContext(
    val dirtyState: VaultDirtyState,
    val hasUnpushedCommits: Boolean,
    val posture: EnvironmentPosture,
    val modelSnapshot: TimingModelSnapshot,
    val preset: TimingPreset,
    val nowMs: Long,
    val lastRemoteCheckMs: Long,
    val lastWriteMs: Long,
    val lastCommitSha: String,
    val remoteCommitEtag: String,
    val etagBoundCommitSha: String,
    val lastPrefetchSha: String,
    val lastPrefetchMs: Long,
    val isSessionIdle: Boolean,
)

sealed interface UnlockPrefetchPlan {
    data class Skip(val reason: String) : UnlockPrefetchPlan
    data class PrefetchEtag(val sendEtag: Boolean) : UnlockPrefetchPlan
}

sealed interface OpenPullPlan {
    data class SkipNetworkCheck(val reason: String) : OpenPullPlan
    data class LocalMergeOnly(val prefetchedSha: String) : OpenPullPlan
    data class EtagFastPathCheck(val sendEtag: Boolean) : OpenPullPlan
    data object OfflineNoOp : OpenPullPlan
}

sealed interface ExitPushPlan {
    data class Skip(val reason: String) : ExitPushPlan
    data class DeferWithGrace(val delayMs: Long, val checkStatusFirst: Boolean) : ExitPushPlan
    data class OptimisticPush(val settleDelayMs: Long, val checkStatusFirst: Boolean) : ExitPushPlan
}

sealed interface ScreenOffPushPlan {
    data class Skip(val reason: String) : ScreenOffPushPlan
    data class ExpeditedBackgroundPush(val settleDelayMs: Long, val checkStatusFirst: Boolean) : ScreenOffPushPlan
}

sealed interface ManualTransferPlan {
    data object UserInitiatedTransfer : ManualTransferPlan
}

/**
 * Pure Kotlin decision engine combining local [VaultDirtyState], [EnvironmentPosture],
 * [TimingModelSnapshot], and [TimingPreset] with zero Android framework dependencies.
 */
object SyncDecisionEngine {

    /**
     * An HTTP ETag is only trustworthy when it was recorded against the current local commit SHA.
     * Prevents stale 304 responses after local commits/pushes or branch resets.
     */
    fun isEtagTrustworthy(
        cachedEtag: String,
        etagBoundCommitSha: String,
        localCommitSha: String,
    ): Boolean {
        if (cachedEtag.isBlank() || etagBoundCommitSha.isBlank() || localCommitSha.isBlank()) {
            return false
        }
        return etagBoundCommitSha.equals(localCommitSha, ignoreCase = true)
    }

    fun unlockPrefetchCooldownMs(preset: TimingPreset): Long = when (preset) {
        TimingPreset.ECO -> 3 * 60_000L
        TimingPreset.BALANCED -> 2 * 60_000L
        TimingPreset.INSTANT -> 60_000L
    }

    fun homeExitQuiescenceMs(preset: TimingPreset): Long = 0L

    fun screenOffSettleMs(preset: TimingPreset): Long = when (preset) {
        TimingPreset.ECO -> 4_000L
        TimingPreset.BALANCED -> 2_500L
        TimingPreset.INSTANT -> 0L
    }

    fun decideUnlockPrefetch(ctx: SyncDecisionContext): UnlockPrefetchPlan {
        if (!ctx.isSessionIdle) return UnlockPrefetchPlan.Skip("session_active")
        if (!ctx.posture.isOnline) {
            return UnlockPrefetchPlan.Skip("offline")
        }
        if (ctx.posture.isPowerSaveMode ||
            ctx.posture.isThermalThrottled ||
            ctx.posture.isStandbyRestricted ||
            ctx.posture.isLowBattery
        ) {
            return UnlockPrefetchPlan.Skip("posture_${ctx.posture.policyLabel.name.lowercase()}")
        }
        val cooldown = unlockPrefetchCooldownMs(ctx.preset)
        val lastAnyCheck = maxOf(ctx.lastRemoteCheckMs, ctx.lastPrefetchMs)
        if (lastAnyCheck > 0L && ctx.nowMs - lastAnyCheck < cooldown) {
            return UnlockPrefetchPlan.Skip("cooldown")
        }
        val sendEtag = isEtagTrustworthy(
            cachedEtag = ctx.remoteCommitEtag,
            etagBoundCommitSha = ctx.etagBoundCommitSha,
            localCommitSha = ctx.lastCommitSha,
        )
        return UnlockPrefetchPlan.PrefetchEtag(sendEtag = sendEtag)
    }

    const val OPEN_CHECK_COOLDOWN_MS = 10_000L

    fun decideObsidianOpen(ctx: SyncDecisionContext): OpenPullPlan {
        // If unlock prefetch already warmed .git with a newer commit, merge locally with zero network wait.
        val hasNewPrefetch = ctx.lastPrefetchSha.isNotBlank() &&
            !ctx.lastPrefetchSha.equals(ctx.lastCommitSha, ignoreCase = true) &&
            (
                ctx.lastCommitSha.isBlank() ||
                    !ctx.lastPrefetchSha.startsWith(ctx.lastCommitSha, ignoreCase = true)
                )
        if (hasNewPrefetch) {
            return OpenPullPlan.LocalMergeOnly(prefetchedSha = ctx.lastPrefetchSha)
        }

        val lastAnyCheckMs = maxOf(ctx.lastRemoteCheckMs, ctx.lastPrefetchMs)
        if (lastAnyCheckMs > 0L && ctx.nowMs - lastAnyCheckMs in 0L until OPEN_CHECK_COOLDOWN_MS) {
            return OpenPullPlan.SkipNetworkCheck("recent_check_cooldown")
        }

        if (!ctx.posture.isOnline) {
            return OpenPullPlan.OfflineNoOp
        }

        val sendEtag = isEtagTrustworthy(
            cachedEtag = ctx.remoteCommitEtag,
            etagBoundCommitSha = ctx.etagBoundCommitSha,
            localCommitSha = ctx.lastCommitSha,
        )
        return OpenPullPlan.EtagFastPathCheck(sendEtag = sendEtag)
    }

    fun decideAppSwitchExit(
        targetPackage: String,
        ctx: SyncDecisionContext,
    ): ExitPushPlan {
        if (ctx.dirtyState == VaultDirtyState.CLEAN && !ctx.hasUnpushedCommits) {
            return ExitPushPlan.Skip("clean_no_ahead")
        }
        val baseGrace = if (ctx.posture.isHealthyForAdaptiveGrace) {
            AdaptiveTimingMath.computeAppSwitchGraceMs(
                bounceRate = ctx.modelSnapshot.bounceRateFor(targetPackage),
                preset = ctx.preset,
            )
        } else {
            // Under power save or thermal pressure, avoid holding extended wake windows.
            AdaptiveTimingMath.computeAppSwitchGraceMs(bounceRate = 0.0, preset = ctx.preset)
        }
        val checkStatusFirst = ctx.dirtyState == VaultDirtyState.UNCERTAIN && !ctx.hasUnpushedCommits
        return ExitPushPlan.DeferWithGrace(
            delayMs = baseGrace,
            checkStatusFirst = checkStatusFirst,
        )
    }

    fun decideHomeExit(ctx: SyncDecisionContext): ExitPushPlan {
        if (ctx.dirtyState == VaultDirtyState.CLEAN && !ctx.hasUnpushedCommits) {
            return ExitPushPlan.Skip("clean_no_ahead")
        }
        val checkStatusFirst = ctx.dirtyState == VaultDirtyState.UNCERTAIN && !ctx.hasUnpushedCommits
        return ExitPushPlan.OptimisticPush(
            settleDelayMs = 0L,
            checkStatusFirst = checkStatusFirst,
        )
    }

    fun decideScreenOff(ctx: SyncDecisionContext): ScreenOffPushPlan {
        if (ctx.dirtyState == VaultDirtyState.CLEAN && !ctx.hasUnpushedCommits) {
            return ScreenOffPushPlan.Skip("clean_no_ahead")
        }
        val settleMs = screenOffSettleMs(ctx.preset)
        val checkStatusFirst = ctx.dirtyState == VaultDirtyState.UNCERTAIN && !ctx.hasUnpushedCommits
        return ScreenOffPushPlan.ExpeditedBackgroundPush(
            settleDelayMs = settleMs,
            checkStatusFirst = checkStatusFirst,
        )
    }

    fun decideManualTransfer(): ManualTransferPlan = ManualTransferPlan.UserInitiatedTransfer
}
