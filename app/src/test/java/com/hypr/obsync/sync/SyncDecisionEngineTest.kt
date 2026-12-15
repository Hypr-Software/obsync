package com.hypr.obsync.sync

import android.app.usage.UsageStatsManager
import android.os.PowerManager
import com.hypr.obsync.data.local.AppSwitchHabitEntity
import com.hypr.obsync.data.prefs.TimingPreset
import com.hypr.obsync.sync.timing.AdaptiveTimingMath
import com.hypr.obsync.sync.timing.EnvironmentPosture
import com.hypr.obsync.sync.timing.ExitPushPlan
import com.hypr.obsync.sync.timing.NetworkPosture
import com.hypr.obsync.sync.timing.OpenPullPlan
import com.hypr.obsync.sync.timing.ScreenOffPushPlan
import com.hypr.obsync.sync.timing.SyncDecisionContext
import com.hypr.obsync.sync.timing.SyncDecisionEngine
import com.hypr.obsync.sync.timing.TimingModelSnapshot
import com.hypr.obsync.sync.timing.UnlockPrefetchPlan
import com.hypr.obsync.sync.timing.VaultDirtyState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncDecisionEngineTest {

    private fun baseContext(
        dirtyState: VaultDirtyState = VaultDirtyState.CLEAN,
        hasUnpushedCommits: Boolean = false,
        posture: EnvironmentPosture = EnvironmentPosture(),
        modelSnapshot: TimingModelSnapshot = TimingModelSnapshot(),
        preset: TimingPreset = TimingPreset.BALANCED,
        nowMs: Long = 10_000_000L,
        lastRemoteCheckMs: Long = 0L,
        lastWriteMs: Long = 0L,
        lastCommitSha: String = "abc1234",
        remoteCommitEtag: String = "\"etag-v1\"",
        etagBoundCommitSha: String = "abc1234",
        lastPrefetchSha: String = "",
        lastPrefetchMs: Long = 0L,
        isSessionIdle: Boolean = true,
    ): SyncDecisionContext = SyncDecisionContext(
        dirtyState = dirtyState,
        hasUnpushedCommits = hasUnpushedCommits,
        posture = posture,
        modelSnapshot = modelSnapshot,
        preset = preset,
        nowMs = nowMs,
        lastRemoteCheckMs = lastRemoteCheckMs,
        lastWriteMs = lastWriteMs,
        lastCommitSha = lastCommitSha,
        remoteCommitEtag = remoteCommitEtag,
        etagBoundCommitSha = etagBoundCommitSha,
        lastPrefetchSha = lastPrefetchSha,
        lastPrefetchMs = lastPrefetchMs,
        isSessionIdle = isSessionIdle,
    )

    @Test
    fun `isEtagTrustworthy rejects mismatched or blank SHA bindings`() {
        assertTrue(SyncDecisionEngine.isEtagTrustworthy("\"e1\"", "abc123", "abc123"))
        assertTrue(SyncDecisionEngine.isEtagTrustworthy("\"e1\"", "ABC123", "abc123"))
        assertFalse(SyncDecisionEngine.isEtagTrustworthy("\"e1\"", "oldsha", "newsha"))
        assertFalse(SyncDecisionEngine.isEtagTrustworthy("\"e1\"", "", "abc123"))
        assertFalse(SyncDecisionEngine.isEtagTrustworthy("", "abc123", "abc123"))
        assertFalse(SyncDecisionEngine.isEtagTrustworthy("\"e1\"", "abc123", ""))
    }

    @Test
    fun `clean exit with no unpushed commits skips push on home app-switch and screen-off`() {
        val ctx = baseContext(dirtyState = VaultDirtyState.CLEAN, hasUnpushedCommits = false)

        assertTrue(SyncDecisionEngine.decideHomeExit(ctx) is ExitPushPlan.Skip)
        assertTrue(SyncDecisionEngine.decideAppSwitchExit("com.chrome", ctx) is ExitPushPlan.Skip)
        assertTrue(SyncDecisionEngine.decideScreenOff(ctx) is ScreenOffPushPlan.Skip)
    }

    @Test
    fun `clean watcher but unpushed commits still triggers exit push`() {
        val ctx = baseContext(dirtyState = VaultDirtyState.CLEAN, hasUnpushedCommits = true)

        val homePlan = SyncDecisionEngine.decideHomeExit(ctx) as ExitPushPlan.OptimisticPush
        assertFalse(homePlan.checkStatusFirst)

        val screenOffPlan = SyncDecisionEngine.decideScreenOff(ctx) as ScreenOffPushPlan.ExpeditedBackgroundPush
        assertFalse(screenOffPlan.checkStatusFirst)
    }

    @Test
    fun `uncertain dirty state requests silent git status check before pushing`() {
        val ctx = baseContext(dirtyState = VaultDirtyState.UNCERTAIN, hasUnpushedCommits = false)

        val appSwitch = SyncDecisionEngine.decideAppSwitchExit("com.slack", ctx) as ExitPushPlan.DeferWithGrace
        assertTrue(appSwitch.checkStatusFirst)

        val home = SyncDecisionEngine.decideHomeExit(ctx) as ExitPushPlan.OptimisticPush
        assertTrue(home.checkStatusFirst)

        val screenOff = SyncDecisionEngine.decideScreenOff(ctx) as ScreenOffPushPlan.ExpeditedBackgroundPush
        assertTrue(screenOff.checkStatusFirst)
    }

    @Test
    fun `obsidian open merges prefetched sha locally without network call`() {
        val ctx = baseContext(
            lastCommitSha = "aaa1111",
            lastPrefetchSha = "bbb2222",
            posture = EnvironmentPosture(network = NetworkPosture.OFFLINE),
        )

        val plan = SyncDecisionEngine.decideObsidianOpen(ctx)
        assertEquals(OpenPullPlan.LocalMergeOnly("bbb2222"), plan)
    }

    @Test
    fun `obsidian open skips network check within 10 seconds of last check`() {
        val now = 10_000_000L
        val ctx5s = baseContext(
            nowMs = now,
            lastRemoteCheckMs = now - 5_000L,
            preset = TimingPreset.BALANCED,
        )
        assertEquals(OpenPullPlan.SkipNetworkCheck("recent_check_cooldown"), SyncDecisionEngine.decideObsidianOpen(ctx5s))

        val ctxPrefetchRecent = baseContext(
            nowMs = now,
            lastPrefetchMs = now - 9_999L,
            preset = TimingPreset.INSTANT,
        )
        assertEquals(OpenPullPlan.SkipNetworkCheck("recent_check_cooldown"), SyncDecisionEngine.decideObsidianOpen(ctxPrefetchRecent))

        val ctxAfter10s = baseContext(
            nowMs = now,
            lastRemoteCheckMs = now - 10_000L,
            preset = TimingPreset.BALANCED,
        )
        assertEquals(OpenPullPlan.EtagFastPathCheck(sendEtag = true), SyncDecisionEngine.decideObsidianOpen(ctxAfter10s))

        val ctxNewPrefetch = baseContext(
            nowMs = now,
            lastCommitSha = "aaa1111",
            lastPrefetchSha = "bbb2222",
            lastPrefetchMs = now - 2_000L,
        )
        assertEquals(OpenPullPlan.LocalMergeOnly("bbb2222"), SyncDecisionEngine.decideObsidianOpen(ctxNewPrefetch))
    }

    @Test
    fun `home exit syncs immediately with zero settle delay`() {
        val ctx = baseContext(
            dirtyState = VaultDirtyState.DIRTY,
            hasUnpushedCommits = false,
            lastWriteMs = 10_000_000L,
            nowMs = 10_000_000L,
        )

        val homePlan = SyncDecisionEngine.decideHomeExit(ctx) as ExitPushPlan.OptimisticPush
        assertEquals(0L, homePlan.settleDelayMs)
        assertFalse(homePlan.checkStatusFirst)
    }

    @Test
    fun `obsidian open returns offline noop when offline and stale`() {
        val ctx = baseContext(
            posture = EnvironmentPosture(network = NetworkPosture.OFFLINE),
            lastRemoteCheckMs = 0L,
        )

        assertEquals(OpenPullPlan.OfflineNoOp, SyncDecisionEngine.decideObsidianOpen(ctx))
    }

    @Test
    fun `obsidian open disables etag when bound sha drifted`() {
        val ctx = baseContext(
            lastCommitSha = "newsha",
            etagBoundCommitSha = "oldsha",
            remoteCommitEtag = "\"e1\"",
        )

        val plan = SyncDecisionEngine.decideObsidianOpen(ctx) as OpenPullPlan.EtagFastPathCheck
        assertFalse(plan.sendEtag)
    }

    @Test
    fun `unlock prefetch skips on thermal throttling standby rare power save offline and cooldown`() {
        val now = 10_000_000L

        assertTrue(
            SyncDecisionEngine.decideUnlockPrefetch(
                baseContext(posture = EnvironmentPosture(thermalStatus = PowerManager.THERMAL_STATUS_MODERATE)),
            ) is UnlockPrefetchPlan.Skip,
        )
        assertTrue(
            SyncDecisionEngine.decideUnlockPrefetch(
                baseContext(posture = EnvironmentPosture(standbyBucket = UsageStatsManager.STANDBY_BUCKET_RARE)),
            ) is UnlockPrefetchPlan.Skip,
        )
        assertTrue(
            SyncDecisionEngine.decideUnlockPrefetch(
                baseContext(posture = EnvironmentPosture(isPowerSaveMode = true)),
            ) is UnlockPrefetchPlan.Skip,
        )
        assertTrue(
            SyncDecisionEngine.decideUnlockPrefetch(
                baseContext(posture = EnvironmentPosture(network = NetworkPosture.OFFLINE)),
            ) is UnlockPrefetchPlan.Skip,
        )
        assertTrue(
            SyncDecisionEngine.decideUnlockPrefetch(
                baseContext(nowMs = now, lastPrefetchMs = now - 60_000L),
            ) is UnlockPrefetchPlan.Skip,
        )
    }

    @Test
    fun `unlock prefetch proceeds on online idle session with trustworthy etag after short cooldown`() {
        val now = 10_000_000L
        val plan = SyncDecisionEngine.decideUnlockPrefetch(
            baseContext(
                lastCommitSha = "sha1",
                etagBoundCommitSha = "sha1",
                remoteCommitEtag = "\"etag\"",
                isSessionIdle = true,
                nowMs = now,
                lastPrefetchMs = now - 150_000L,
                posture = EnvironmentPosture(network = NetworkPosture.CELLULAR_LEAN),
            ),
        )
        assertEquals(UnlockPrefetchPlan.PrefetchEtag(sendEtag = true), plan)
    }

    @Test
    fun `unlock prefetch ignores learned active hours histogram`() {
        val histogram = IntArray(AdaptiveTimingMath.HISTOGRAM_SLOTS)
        histogram[0] = 50 // User normally only opens around midnight
        val model = TimingModelSnapshot(openHistogram = histogram)
        val middayMs = 12 * 60 * 60_000L

        val plan = SyncDecisionEngine.decideUnlockPrefetch(
            baseContext(
                nowMs = middayMs,
                lastPrefetchMs = 0L,
                lastRemoteCheckMs = 0L,
                modelSnapshot = model,
                isSessionIdle = true,
            ),
        )
        assertEquals(UnlockPrefetchPlan.PrefetchEtag(sendEtag = true), plan)
    }

    @Test
    fun `thermal throttling drops adaptive app switch grace to minimum bound`() {
        val hotApp = AppSwitchHabitEntity(
            packageName = "com.notes.ref",
            bounceRateEwma = 0.95,
            switchCount = 20,
            returnCount = 19,
        )
        val model = TimingModelSnapshot(habitsByPackage = mapOf(hotApp.packageName to hotApp))
        val healthy = SyncDecisionEngine.decideAppSwitchExit(
            hotApp.packageName,
            baseContext(dirtyState = VaultDirtyState.DIRTY, modelSnapshot = model),
        ) as ExitPushPlan.DeferWithGrace
        val throttled = SyncDecisionEngine.decideAppSwitchExit(
            hotApp.packageName,
            baseContext(
                dirtyState = VaultDirtyState.DIRTY,
                modelSnapshot = model,
                posture = EnvironmentPosture(thermalStatus = PowerManager.THERMAL_STATUS_SEVERE),
            ),
        ) as ExitPushPlan.DeferWithGrace

        assertTrue(healthy.delayMs > throttled.delayMs)
        assertEquals(
            AdaptiveTimingMath.computeAppSwitchGraceMs(0.0, TimingPreset.BALANCED),
            throttled.delayMs,
        )
    }
}
