package com.hypr.obsync.sync

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.PowerManager
import com.hypr.obsync.R
import com.hypr.obsync.data.local.SyncOutcome
import com.hypr.obsync.data.local.SyncTrigger
import com.hypr.obsync.data.prefs.ObsyncSettings
import com.hypr.obsync.git.GitSyncResult
import com.hypr.obsync.sync.dispatch.BackgroundSyncDispatcher
import com.hypr.obsync.sync.timing.AdaptiveTimingStore
import com.hypr.obsync.sync.timing.EnvironmentPosture
import com.hypr.obsync.sync.timing.EnvironmentPostureProvider
import com.hypr.obsync.sync.timing.ExitPushPlan
import com.hypr.obsync.sync.timing.OpenPullPlan
import com.hypr.obsync.sync.timing.ScreenOffPushPlan
import com.hypr.obsync.sync.timing.SyncDecisionContext
import com.hypr.obsync.sync.timing.SyncDecisionEngine
import com.hypr.obsync.sync.timing.TimingModelSnapshot
import com.hypr.obsync.sync.timing.VaultDirtyState
import com.hypr.obsync.sync.timing.VaultDirtyTracker
import com.hypr.obsync.sync.timing.VaultTrackerSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Process-wide singleton coordinating Obsidian open/quit/home/app-switch/screen-off/unlock detection.
 * Combines local [VaultDirtyTracker] state, [EnvironmentPostureProvider], [AdaptiveTimingStore],
 * and [SyncDecisionEngine] to skip unnecessary network checks/pushes and avoid premature pills.
 */
class ObsidianWatcherCoordinator(
    private val context: Context,
    private val syncOrchestrator: SyncOrchestrator,
    private val dirtyTracker: VaultDirtyTracker? = null,
    private val postureProvider: EnvironmentPostureProvider? = null,
    private val timingStore: AdaptiveTimingStore? = null,
    private val backgroundSyncDispatcher: BackgroundSyncDispatcher? = null,
) {
    private enum class SessionState {
        IDLE,
        OBSIDIAN_ACTIVE,
        PENDING_EXIT,
    }

    private enum class ScreenOffSyncOutcome {
        NONE,
        IN_PROGRESS,
        SYNCED,
        FAILED,
        OFFLINE,
    }

    private class SyncRunState(
        val generation: Long,
        val trigger: SyncTrigger,
        var fromScreenOff: Boolean,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var settingsLoaded = false
    private var latestSettings = ObsyncSettings()
    private var masterEnabled = false
    private var watcherEnabled = true
    private var isSignedIn = false
    private var vaultStateLoaded = false
    private var hasActiveVault = false
    private var vaultHasUnpushedCommits = false
    private var vaultLastCommitSha = ""

    @Volatile
    private var targetPackage = DEFAULT_OBSIDIAN_PACKAGE

    private var sessionState = SessionState.IDLE
    private var pendingIsHomeExit = false
    private var leftObsidianAtMs = 0L
    private var exitJob: Job? = null

    private var pendingSwitchPackage: String? = null
    private var pendingSwitchAtMs = 0L
    private var bounceObservationJob: Job? = null

    private var syncJob: Job? = null
    private var activeRun: SyncRunState? = null
    private var syncGeneration = 0L

    private var lastOpenSyncMs = 0L
    private var lastExitSyncMs = 0L

    private var pendingPackageBeforeSettings: String? = null
    private var lastObservedPackage: String? = null
    private var lastObservedPackageMs = 0L
    private var wasObsidianActiveBeforeScreenOff = false

    private var screenOffSyncOutcome = ScreenOffSyncOutcome.NONE
    private var revealScreenOffResultOnCompletion = false

    private var pendingOfflineTrigger: SyncTrigger? = null
    private var pendingOfflineFromScreenOff = false
    private var reconnectCallback: ConnectivityManager.NetworkCallback? = null

    private var cachedLauncherPackages: Set<String> = emptySet()
    private var lastLauncherQueryMs = 0L

    fun isTargetPackage(pkg: String): Boolean = pkg == targetPackage

    fun updateSettings(settings: ObsyncSettings) {
        scope.launch {
            settingsLoaded = true
            latestSettings = settings
            masterEnabled = settings.masterEnabled
            watcherEnabled = settings.watcherEnabled
            isSignedIn = settings.isSignedIn
            targetPackage = settings.obsidianPackageName.ifBlank { DEFAULT_OBSIDIAN_PACKAGE }

            if (!masterEnabled || !watcherEnabled) {
                pendingPackageBeforeSettings = null
                backgroundSyncDispatcher?.cancelDeferredPush()
                resetSessionLocked()
                PillToastBus.resolveSyncing(context.getString(R.string.sync_pill_cancelled), PillToastTone.ERROR)
                return@launch
            }

            val pending = pendingPackageBeforeSettings
            pendingPackageBeforeSettings = null
            if (pending != null &&
                System.currentTimeMillis() - lastObservedPackageMs <= COLD_START_REPLAY_WINDOW_MS &&
                isDeviceInteractive() &&
                !isKeyguardLocked()
            ) {
                handleWindowPackageLocked(pending, System.currentTimeMillis())
            }
        }
    }

    fun updateHasActiveVault(hasVault: Boolean) {
        scope.launch {
            vaultStateLoaded = true
            hasActiveVault = hasVault
            if (!hasVault) {
                vaultHasUnpushedCommits = false
                vaultLastCommitSha = ""
                dirtyTracker?.detach()
                PillToastBus.resolveSyncing(context.getString(R.string.sync_pill_no_vault), PillToastTone.ERROR)
            }
        }
    }

    fun updateActiveVaultState(
        hasVault: Boolean,
        localPath: String,
        hasUnpushedCommits: Boolean,
        lastCommitSha: String = "",
    ) {
        scope.launch {
            vaultStateLoaded = true
            hasActiveVault = hasVault
            vaultHasUnpushedCommits = hasUnpushedCommits
            vaultLastCommitSha = lastCommitSha
            if (hasVault && localPath.isNotBlank()) {
                withContext(Dispatchers.IO) {
                    dirtyTracker?.attachVault(localPath)
                }
            } else {
                dirtyTracker?.detach()
                if (!hasVault) {
                    PillToastBus.resolveSyncing(context.getString(R.string.sync_pill_no_vault), PillToastTone.ERROR)
                }
            }
        }
    }

    fun updateActiveVaultPath(localPath: String) {
        scope.launch(Dispatchers.IO) {
            if (localPath.isNotBlank()) {
                dirtyTracker?.attachVault(localPath)
            } else {
                dirtyTracker?.detach()
            }
        }
    }

    fun onServiceDisconnected() {
        scope.launch {
            pendingPackageBeforeSettings = null
            wasObsidianActiveBeforeScreenOff = false
            resetSessionLocked()
        }
    }

    fun onWindowStateChanged(rawPackageName: String?) {
        val pkg = rawPackageName?.trim().orEmpty()
        if (pkg.isEmpty() || isTransientSystemPackage(pkg)) return

        scope.launch {
            val now = System.currentTimeMillis()
            lastObservedPackage = pkg
            lastObservedPackageMs = now
            if (pkg != targetPackage) {
                wasObsidianActiveBeforeScreenOff = false
            }

            if (!settingsLoaded) {
                pendingPackageBeforeSettings = pkg
                return@launch
            }
            if (!masterEnabled || !watcherEnabled) return@launch
            if (!isDeviceInteractive()) return@launch
            if (isKeyguardLocked()) {
                // During biometric/face unlock, Android can deliver Obsidian's window event
                // milliseconds before isKeyguardLocked() clears; replay it on ACTION_USER_PRESENT.
                if (pkg == targetPackage) {
                    wasObsidianActiveBeforeScreenOff = true
                }
                return@launch
            }

            handleWindowPackageLocked(pkg, now)
        }
    }

    private suspend fun handleWindowPackageLocked(pkg: String, now: Long) {
        val isObsidian = pkg == targetPackage
        if (isObsidian) {
            wasObsidianActiveBeforeScreenOff = false
        }

        if (screenOffSyncOutcome != ScreenOffSyncOutcome.NONE) {
            flushUnlockToastIfReadyLocked(aboutToOpenObsidian = isObsidian)
        }

        if (isObsidian) {
            handleObsidianFocusedLocked(now)
        } else {
            handleOtherPackageFocusedLocked(pkg, now)
        }
    }

    fun onScreenOff() {
        scope.launch {
            exitJob?.cancel()
            exitJob = null
            pendingIsHomeExit = false
            wasObsidianActiveBeforeScreenOff = sessionState == SessionState.OBSIDIAN_ACTIVE

            if (sessionState != SessionState.IDLE) {
                sessionState = SessionState.IDLE
                if (masterEnabled && watcherEnabled) {
                    val now = System.currentTimeMillis()
                    if (now - lastExitSyncMs >= EXIT_DEDUP_MS) {
                        val ctx = buildDecisionContext(now)
                        when (val plan = SyncDecisionEngine.decideScreenOff(ctx)) {
                            is ScreenOffPushPlan.Skip -> {
                                recordCleanExitSkipped(
                                    eventType = "screen_off",
                                    ctx = ctx,
                                    reason = plan.reason,
                                )
                            }

                            is ScreenOffPushPlan.ExpeditedBackgroundPush -> {
                                lastExitSyncMs = now
                                val capturedGen = dirtyTracker?.captureGeneration()
                                val dispatched = if (backgroundSyncDispatcher != null) {
                                    backgroundSyncDispatcher.dispatchDeferredPush(
                                        delayMs = plan.settleDelayMs,
                                        reason = "screen_off",
                                        checkStatusFirst = plan.checkStatusFirst,
                                        dirtyGeneration = capturedGen ?: -1L,
                                    ).scheduled
                                } else {
                                    false
                                }
                                recordTransition(
                                    eventType = "screen_off",
                                    ctx = ctx,
                                    actionTaken = if (dispatched) "wm_expedited_push" else "direct_push",
                                    delayMs = plan.settleDelayMs,
                                )
                                if (!dispatched) {
                                    triggerSyncLocked(
                                        trigger = SyncTrigger.OBSIDIAN_EXIT,
                                        showPillToast = false,
                                        fromScreenOff = true,
                                        useSmartOpen = false,
                                        checkStatusIfUncertain = plan.checkStatusFirst,
                                        capturedDirtyGeneration = capturedGen,
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (syncJob?.isActive == true && activeRun?.trigger == SyncTrigger.OBSIDIAN_EXIT) {
                activeRun?.fromScreenOff = true
                screenOffSyncOutcome = ScreenOffSyncOutcome.IN_PROGRESS
                revealScreenOffResultOnCompletion = false
            }
        }
    }

    fun onScreenOffBackgroundStarted() {
        scope.launch {
            if (sessionState == SessionState.IDLE) {
                screenOffSyncOutcome = ScreenOffSyncOutcome.IN_PROGRESS
                revealScreenOffResultOnCompletion = false
            }
        }
    }

    fun onScreenOffBackgroundCompleted(result: GitSyncResult?) {
        scope.launch {
            val openQueued = activeRun?.trigger == SyncTrigger.OBSIDIAN_OPEN &&
                sessionState == SessionState.OBSIDIAN_ACTIVE
            handleScreenOffSyncCompletedLocked(
                result = result,
                suppressSuccessBecauseOpenQueued = openQueued,
            )
        }
    }

    fun onDeviceUnlocked() {
        scope.launch {
            if (!isDeviceInteractive() || isKeyguardLocked()) return@launch
            if (!settingsLoaded || !masterEnabled || !watcherEnabled) return@launch

            val unlockingIntoObsidian =
                (lastObservedPackage == targetPackage || wasObsidianActiveBeforeScreenOff) &&
                    sessionState != SessionState.OBSIDIAN_ACTIVE &&
                    !PillToastBus.isObsyncWindowActive.value
            wasObsidianActiveBeforeScreenOff = false

            if (unlockingIntoObsidian) {
                backgroundSyncDispatcher?.cancelDeferredPush()
            }

            flushUnlockToastIfReadyLocked(aboutToOpenObsidian = unlockingIntoObsidian)

            if (unlockingIntoObsidian) {
                PillToastBus.onExternalAppFocused(clearAppForeground = true)
                handleObsidianFocusedLocked(System.currentTimeMillis())
            } else if (hasActiveVault && isSignedIn && sessionState == SessionState.IDLE) {
                scope.launch(Dispatchers.IO) {
                    runCatching { syncOrchestrator.performUnlockPrefetch() }
                }
            }
        }
    }

    private fun flushUnlockToastIfReadyLocked(aboutToOpenObsidian: Boolean) {
        if (!aboutToOpenObsidian &&
            (PillToastBus.isAppInForeground.value || PillToastBus.isObsyncWindowActive.value)
        ) {
            screenOffSyncOutcome = ScreenOffSyncOutcome.NONE
            revealScreenOffResultOnCompletion = false
            return
        }

        when (screenOffSyncOutcome) {
            ScreenOffSyncOutcome.NONE -> Unit

            ScreenOffSyncOutcome.SYNCED -> {
                screenOffSyncOutcome = ScreenOffSyncOutcome.NONE
                revealScreenOffResultOnCompletion = false
                if (!aboutToOpenObsidian) {
                    PillToastBus.emit(
                        context = context,
                        message = context.getString(R.string.sync_pill_synced_background),
                        tone = PillToastTone.SUCCESS,
                    )
                }
            }

            ScreenOffSyncOutcome.FAILED -> {
                screenOffSyncOutcome = ScreenOffSyncOutcome.NONE
                revealScreenOffResultOnCompletion = false
                if (!aboutToOpenObsidian) {
                    PillToastBus.emit(
                        context = context,
                        message = context.getString(R.string.sync_pill_background_failed),
                        tone = PillToastTone.ERROR,
                    )
                }
            }

            ScreenOffSyncOutcome.OFFLINE -> {
                screenOffSyncOutcome = ScreenOffSyncOutcome.NONE
                revealScreenOffResultOnCompletion = false
                if (!aboutToOpenObsidian) {
                    PillToastBus.emit(
                        context = context,
                        message = "",
                        tone = PillToastTone.OFFLINE,
                    )
                }
            }

            ScreenOffSyncOutcome.IN_PROGRESS -> {
                if (!revealScreenOffResultOnCompletion) {
                    revealScreenOffResultOnCompletion = true
                    if (aboutToOpenObsidian) {
                        PillToastBus.onExternalAppFocused(clearAppForeground = true)
                    }
                    PillToastBus.emit(
                        context = context,
                        message = context.getString(R.string.sync_pill_saving_changes),
                        tone = PillToastTone.SYNCING,
                    )
                }
            }
        }
    }

    private fun handleObsidianFocusedLocked(now: Long) {
        exitJob?.cancel()
        exitJob = null
        pendingIsHomeExit = false
        recordBounceReturnIfPending(now)

        when (sessionState) {
            SessionState.PENDING_EXIT -> {
                sessionState = SessionState.OBSIDIAN_ACTIVE
                val awayMs = now - leftObsidianAtMs
                if (awayMs >= PENDING_EXIT_REOPEN_MIN_AWAY_MS) {
                    recordObsidianOpenAndEvaluate(now)
                }
            }

            SessionState.OBSIDIAN_ACTIVE -> {
                // Duplicate window-state event while Obsidian is already active: ignore.
            }

            SessionState.IDLE -> {
                sessionState = SessionState.OBSIDIAN_ACTIVE
                recordObsidianOpenAndEvaluate(now)
            }
        }
    }

    private fun recordObsidianOpenAndEvaluate(now: Long) {
        scope.launch(Dispatchers.IO) {
            timingStore?.recordObsidianOpen(now)
        }
        val ctx = buildDecisionContext(now)
        when (val plan = SyncDecisionEngine.decideObsidianOpen(ctx)) {
            is OpenPullPlan.SkipNetworkCheck -> {
                recordTransition(
                    eventType = "obsidian_open",
                    ctx = ctx,
                    actionTaken = "skip_${plan.reason}",
                )
            }

            OpenPullPlan.OfflineNoOp -> {
                recordTransition(
                    eventType = "obsidian_open",
                    ctx = ctx,
                    actionTaken = "offline_noop",
                )
                pendingOfflineTrigger = SyncTrigger.OBSIDIAN_OPEN
                pendingOfflineFromScreenOff = false
                ensureReconnectCallbackRegistered()
                if (isDeviceInteractive() && !isKeyguardLocked()) {
                    PillToastBus.emit(
                        context = context,
                        message = "",
                        tone = PillToastTone.OFFLINE,
                    )
                }
            }

            is OpenPullPlan.LocalMergeOnly -> {
                lastOpenSyncMs = now
                recordTransition(
                    eventType = "obsidian_open",
                    ctx = ctx,
                    actionTaken = "local_merge_prefetch",
                )
                triggerSyncLocked(
                    trigger = SyncTrigger.OBSIDIAN_OPEN,
                    showPillToast = true,
                    useSmartOpen = true,
                )
            }

            is OpenPullPlan.EtagFastPathCheck -> {
                lastOpenSyncMs = now
                recordTransition(
                    eventType = "obsidian_open",
                    ctx = ctx,
                    actionTaken = if (plan.sendEtag) "etag_check" else "full_head_check",
                )
                triggerSyncLocked(
                    trigger = SyncTrigger.OBSIDIAN_OPEN,
                    showPillToast = true,
                    useSmartOpen = true,
                )
            }
        }
    }

    private suspend fun handleOtherPackageFocusedLocked(pkg: String, now: Long) {
        if (sessionState == SessionState.IDLE) return

        val isHome = isHomeLauncherPackage(pkg)
        if (isHome) {
            if (sessionState == SessionState.OBSIDIAN_ACTIVE ||
                (sessionState == SessionState.PENDING_EXIT && !pendingIsHomeExit)
            ) {
                if (sessionState == SessionState.OBSIDIAN_ACTIVE) {
                    leftObsidianAtMs = now
                }
                val ctx = buildDecisionContext(now)
                when (val plan = SyncDecisionEngine.decideHomeExit(ctx)) {
                    is ExitPushPlan.Skip -> {
                        sessionState = SessionState.IDLE
                        recordCleanExitSkipped(
                            eventType = "home_exit",
                            ctx = ctx,
                            reason = plan.reason,
                        )
                    }

                    is ExitPushPlan.OptimisticPush -> {
                        recordTransition(
                            eventType = "home_exit",
                            ctx = ctx,
                            actionTaken = "optimistic_push",
                            delayMs = plan.settleDelayMs,
                        )
                        scheduleExitLocked(
                            delayMs = plan.settleDelayMs,
                            isHomeExit = true,
                            checkStatusIfUncertain = plan.checkStatusFirst,
                        )
                    }

                    is ExitPushPlan.DeferWithGrace -> {
                        scheduleExitLocked(
                            delayMs = plan.delayMs,
                            isHomeExit = true,
                            checkStatusIfUncertain = plan.checkStatusFirst,
                        )
                    }
                }
            }
        } else {
            if (sessionState == SessionState.OBSIDIAN_ACTIVE ||
                (sessionState == SessionState.PENDING_EXIT && pendingIsHomeExit)
            ) {
                if (sessionState == SessionState.OBSIDIAN_ACTIVE) {
                    leftObsidianAtMs = now
                }
                startBounceObservation(pkg, now)
                val ctx = buildDecisionContext(now)
                when (val plan = SyncDecisionEngine.decideAppSwitchExit(pkg, ctx)) {
                    is ExitPushPlan.Skip -> {
                        sessionState = SessionState.IDLE
                        recordCleanExitSkipped(
                            eventType = "app_switch",
                            ctx = ctx,
                            reason = plan.reason,
                            packageName = pkg,
                        )
                    }

                    is ExitPushPlan.DeferWithGrace -> {
                        recordTransition(
                            eventType = "app_switch",
                            ctx = ctx,
                            packageName = pkg,
                            actionTaken = "defer_grace",
                            delayMs = plan.delayMs,
                        )
                        scheduleExitLocked(
                            delayMs = plan.delayMs,
                            isHomeExit = false,
                            checkStatusIfUncertain = plan.checkStatusFirst,
                        )
                    }

                    is ExitPushPlan.OptimisticPush -> {
                        scheduleExitLocked(
                            delayMs = plan.settleDelayMs,
                            isHomeExit = false,
                            checkStatusIfUncertain = plan.checkStatusFirst,
                        )
                    }
                }
            }
        }
    }

    private fun startBounceObservation(pkg: String, now: Long) {
        bounceObservationJob?.cancel()
        pendingSwitchPackage = pkg
        pendingSwitchAtMs = now
        bounceObservationJob = scope.launch {
            delay(BOUNCE_WINDOW_MS)
            val trackedPkg = pendingSwitchPackage
            if (trackedPkg == pkg && pendingSwitchAtMs == now) {
                pendingSwitchPackage = null
                pendingSwitchAtMs = 0L
                withContext(Dispatchers.IO) {
                    timingStore?.recordAppSwitchObservation(
                        packageName = trackedPkg,
                        returnedWithin60s = false,
                        timestampMs = now,
                    )
                }
            }
        }
    }

    private fun recordBounceReturnIfPending(now: Long) {
        val pkg = pendingSwitchPackage ?: return
        val switchedAt = pendingSwitchAtMs
        pendingSwitchPackage = null
        pendingSwitchAtMs = 0L
        bounceObservationJob?.cancel()
        bounceObservationJob = null
        val returnedWithinWindow = switchedAt > 0L && now - switchedAt <= BOUNCE_WINDOW_MS
        scope.launch(Dispatchers.IO) {
            timingStore?.recordAppSwitchObservation(
                packageName = pkg,
                returnedWithin60s = returnedWithinWindow,
                timestampMs = now,
            )
        }
    }

    private fun scheduleExitLocked(
        delayMs: Long,
        isHomeExit: Boolean,
        checkStatusIfUncertain: Boolean,
    ) {
        exitJob?.cancel()
        sessionState = SessionState.PENDING_EXIT
        pendingIsHomeExit = isHomeExit

        exitJob = scope.launch {
            if (delayMs > 0L) {
                delay(delayMs)
            }
            exitJob = null
            pendingIsHomeExit = false
            if (sessionState == SessionState.PENDING_EXIT && masterEnabled && watcherEnabled) {
                sessionState = SessionState.IDLE
                val now = System.currentTimeMillis()
                if (now - lastExitSyncMs >= EXIT_DEDUP_MS) {
                    lastExitSyncMs = now
                    val interactive = isDeviceInteractive() && !isKeyguardLocked()
                    triggerSyncLocked(
                        trigger = SyncTrigger.OBSIDIAN_EXIT,
                        showPillToast = interactive &&
                            !PillToastBus.isAppInForeground.value &&
                            !PillToastBus.isObsyncWindowActive.value,
                        fromScreenOff = !interactive,
                        useSmartOpen = false,
                        checkStatusIfUncertain = checkStatusIfUncertain,
                        capturedDirtyGeneration = dirtyTracker?.captureGeneration(),
                    )
                }
            }
        }
    }

    private fun triggerSyncLocked(
        trigger: SyncTrigger,
        showPillToast: Boolean,
        fromScreenOff: Boolean = false,
        useSmartOpen: Boolean = false,
        checkStatusIfUncertain: Boolean = false,
        capturedDirtyGeneration: Long? = null,
    ) {
        if (vaultStateLoaded && !hasActiveVault) {
            return
        }

        val deferExitPillUntilChecked = trigger == SyncTrigger.OBSIDIAN_EXIT

        if (!NetworkMonitor.isOnline(context)) {
            pendingOfflineTrigger = trigger
            pendingOfflineFromScreenOff = fromScreenOff
            ensureReconnectCallbackRegistered()
            if (fromScreenOff) {
                screenOffSyncOutcome = ScreenOffSyncOutcome.OFFLINE
                revealScreenOffResultOnCompletion = false
            } else if (showPillToast && !deferExitPillUntilChecked && isDeviceInteractive() && !isKeyguardLocked()) {
                PillToastBus.emit(
                    context = context,
                    message = "",
                    tone = PillToastTone.OFFLINE,
                )
            }
            return
        }

        pendingOfflineTrigger = null
        pendingOfflineFromScreenOff = false
        unregisterReconnectCallback()

        val currentRun = activeRun
        if (syncJob?.isActive == true && currentRun?.trigger == trigger) {
            if (fromScreenOff) {
                currentRun.fromScreenOff = true
                screenOffSyncOutcome = ScreenOffSyncOutcome.IN_PROGRESS
                revealScreenOffResultOnCompletion = false
            } else if (showPillToast &&
                PillToastBus.activeToast.value?.tone != PillToastTone.SYNCING &&
                !deferExitPillUntilChecked
            ) {
                emitInitialSyncingPillLocked(trigger)
            }
            return
        }

        val exitCurrentlyShowingSyncing = trigger == SyncTrigger.OBSIDIAN_OPEN &&
            syncJob?.isActive == true &&
            currentRun?.trigger == SyncTrigger.OBSIDIAN_EXIT &&
            PillToastBus.activeToast.value?.tone == PillToastTone.SYNCING

        if (showPillToast && !fromScreenOff && isSignedIn && !exitCurrentlyShowingSyncing && !deferExitPillUntilChecked) {
            emitInitialSyncingPillLocked(trigger)
        }

        val runState = SyncRunState(
            generation = ++syncGeneration,
            trigger = trigger,
            fromScreenOff = fromScreenOff,
        )
        activeRun = runState
        if (fromScreenOff) {
            screenOffSyncOutcome = ScreenOffSyncOutcome.IN_PROGRESS
            revealScreenOffResultOnCompletion = false
        }

        syncJob = scope.launch(Dispatchers.IO) {
            var syncResult: GitSyncResult? = null
            try {
                syncResult = when {
                    trigger == SyncTrigger.OBSIDIAN_OPEN && useSmartOpen -> {
                        syncOrchestrator.performSmartOpenSync(showPillToast = showPillToast)
                    }

                    trigger == SyncTrigger.OBSIDIAN_EXIT -> {
                        syncOrchestrator.performOptimisticExitPush(
                            showPillToast = showPillToast,
                            checkStatusIfUncertain = checkStatusIfUncertain,
                            capturedDirtyGeneration = capturedDirtyGeneration,
                        )
                    }

                    else -> {
                        syncOrchestrator.performSync(
                            trigger = trigger,
                            showPillToast = showPillToast,
                        )
                    }
                }
            } finally {
                val finishedResult = syncResult
                scope.launch {
                    val isLatestRun = activeRun?.generation == runState.generation
                    val wasScreenOffSync = runState.fromScreenOff ||
                        (
                            trigger == SyncTrigger.OBSIDIAN_EXIT &&
                                screenOffSyncOutcome == ScreenOffSyncOutcome.IN_PROGRESS
                            )
                    if (isLatestRun) {
                        activeRun = null
                    }
                    if (finishedResult == null && showPillToast && !wasScreenOffSync && isLatestRun) {
                        PillToastBus.resolveSyncing(context.getString(R.string.sync_pill_failed), PillToastTone.ERROR)
                    }
                    if (wasScreenOffSync && trigger == SyncTrigger.OBSIDIAN_EXIT) {
                        val openQueued = !isLatestRun &&
                            activeRun?.trigger == SyncTrigger.OBSIDIAN_OPEN &&
                            sessionState == SessionState.OBSIDIAN_ACTIVE
                        handleScreenOffSyncCompletedLocked(
                            result = finishedResult,
                            suppressSuccessBecauseOpenQueued = openQueued,
                        )
                    }
                }
            }
        }
    }

    private fun buildDecisionContext(nowMs: Long): SyncDecisionContext {
        val trackerSnap = dirtyTracker?.snapshot?.value ?: VaultTrackerSnapshot(
            dirtyState = VaultDirtyState.UNCERTAIN,
        )
        val posture = postureProvider?.currentPosture() ?: EnvironmentPosture()
        val modelSnapshot = timingStore?.currentSnapshot() ?: TimingModelSnapshot()
        return SyncDecisionContext(
            dirtyState = trackerSnap.dirtyState,
            hasUnpushedCommits = vaultHasUnpushedCommits,
            posture = posture,
            modelSnapshot = modelSnapshot,
            preset = posture.effectiveTimingPreset,
            nowMs = nowMs,
            lastRemoteCheckMs = maxOf(latestSettings.lastRemoteCheckTimestamp, lastOpenSyncMs),
            lastWriteMs = trackerSnap.lastWriteTimestampMs,
            lastCommitSha = vaultLastCommitSha,
            remoteCommitEtag = latestSettings.remoteCommitEtag,
            etagBoundCommitSha = latestSettings.etagBoundCommitSha,
            lastPrefetchSha = latestSettings.lastPrefetchSha,
            lastPrefetchMs = latestSettings.lastPrefetchTimestamp,
            isSessionIdle = sessionState == SessionState.IDLE,
        )
    }

    private fun recordCleanExitSkipped(
        eventType: String,
        ctx: SyncDecisionContext,
        reason: String,
        packageName: String = "",
    ) {
        scope.launch(Dispatchers.IO) {
            timingStore?.recordCleanExitSkipped()
            timingStore?.recordTransition(
                eventType = eventType,
                packageName = packageName,
                dirtyState = ctx.dirtyState.name,
                posture = ctx.posture.policyLabel.name,
                actionTaken = "skip_$reason",
                timestampMs = ctx.nowMs,
            )
        }
    }

    private fun recordTransition(
        eventType: String,
        ctx: SyncDecisionContext,
        actionTaken: String,
        packageName: String = "",
        delayMs: Long = 0L,
    ) {
        scope.launch(Dispatchers.IO) {
            timingStore?.recordTransition(
                eventType = eventType,
                packageName = packageName,
                dirtyState = ctx.dirtyState.name,
                posture = ctx.posture.policyLabel.name,
                actionTaken = actionTaken,
                delayMs = delayMs,
                timestampMs = ctx.nowMs,
            )
        }
    }

    private fun emitInitialSyncingPillLocked(trigger: SyncTrigger) {
        val message = trigger.initialSyncingMessage(context)
        PillToastBus.emit(
            context = context,
            message = message,
            tone = PillToastTone.SYNCING,
        )
    }

    private fun handleScreenOffSyncCompletedLocked(
        result: GitSyncResult?,
        suppressSuccessBecauseOpenQueued: Boolean,
    ) {
        if (result?.outcome == SyncOutcome.ALREADY_UP_TO_DATE) {
            screenOffSyncOutcome = ScreenOffSyncOutcome.NONE
            revealScreenOffResultOnCompletion = false
            PillToastBus.dismissSyncing()
            return
        }
        val synced = result != null && result.outcome != SyncOutcome.FAILED
        val unlockedAndOutsideObsync = isDeviceInteractive() &&
            !isKeyguardLocked() &&
            !PillToastBus.isAppInForeground.value &&
            !PillToastBus.isObsyncWindowActive.value

        if (revealScreenOffResultOnCompletion || (isDeviceInteractive() && !isKeyguardLocked())) {
            screenOffSyncOutcome = ScreenOffSyncOutcome.NONE
            revealScreenOffResultOnCompletion = false
            if (unlockedAndOutsideObsync && !(synced && suppressSuccessBecauseOpenQueued)) {
                PillToastBus.emit(
                    context = context,
                    message = context.getString(if (synced) R.string.sync_pill_synced_background else R.string.sync_pill_background_failed),
                    tone = if (synced) PillToastTone.SUCCESS else PillToastTone.ERROR,
                )
            }
        } else {
            screenOffSyncOutcome = if (synced) {
                ScreenOffSyncOutcome.SYNCED
            } else {
                ScreenOffSyncOutcome.FAILED
            }
        }
    }

    private fun ensureReconnectCallbackRegistered() {
        if (reconnectCallback != null) return
        reconnectCallback = NetworkMonitor.registerReconnectCallback(context) {
            scope.launch {
                val pending = pendingOfflineTrigger ?: return@launch
                val wasFromScreenOff = pendingOfflineFromScreenOff
                if (!masterEnabled || !watcherEnabled) {
                    pendingOfflineTrigger = null
                    pendingOfflineFromScreenOff = false
                    unregisterReconnectCallback()
                    return@launch
                }
                if (!NetworkMonitor.isOnline(context)) return@launch

                pendingOfflineTrigger = null
                pendingOfflineFromScreenOff = false
                unregisterReconnectCallback()

                val unlocked = isDeviceInteractive() && !isKeyguardLocked()
                triggerSyncLocked(
                    trigger = pending,
                    showPillToast = unlocked &&
                        !PillToastBus.isAppInForeground.value &&
                        !PillToastBus.isObsyncWindowActive.value,
                    fromScreenOff = wasFromScreenOff && !unlocked,
                    useSmartOpen = pending == SyncTrigger.OBSIDIAN_OPEN,
                    capturedDirtyGeneration = dirtyTracker?.captureGeneration(),
                )
            }
        }
    }

    private fun unregisterReconnectCallback() {
        val cb = reconnectCallback ?: return
        reconnectCallback = null
        NetworkMonitor.unregisterCallback(context, cb)
    }

    private fun resetSessionLocked() {
        exitJob?.cancel()
        exitJob = null
        bounceObservationJob?.cancel()
        bounceObservationJob = null
        pendingSwitchPackage = null
        pendingSwitchAtMs = 0L
        sessionState = SessionState.IDLE
        pendingIsHomeExit = false
        leftObsidianAtMs = 0L
        lastOpenSyncMs = 0L
        screenOffSyncOutcome = ScreenOffSyncOutcome.NONE
        revealScreenOffResultOnCompletion = false
        pendingOfflineTrigger = null
        pendingOfflineFromScreenOff = false
        unregisterReconnectCallback()
    }

    private fun isDeviceInteractive(): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return powerManager?.isInteractive != false
    }

    private fun isKeyguardLocked(): Boolean {
        val keyguardManager = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        return keyguardManager?.isKeyguardLocked == true
    }

    private suspend fun isHomeLauncherPackage(pkg: String): Boolean {
        if (pkg.contains("launcher", ignoreCase = true) ||
            pkg.endsWith(".home", ignoreCase = true) ||
            pkg.contains(".home.", ignoreCase = true)
        ) {
            return true
        }

        val now = System.currentTimeMillis()
        if (cachedLauncherPackages.isEmpty() || now - lastLauncherQueryMs > LAUNCHER_CACHE_TTL_MS) {
            val queried = withContext(Dispatchers.IO) { queryLauncherPackages() }
            cachedLauncherPackages = queried
            lastLauncherQueryMs = now
        }
        return pkg in cachedLauncherPackages
    }

    private fun queryLauncherPackages(): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val pm = context.packageManager
        val packages = mutableSetOf<String>()

        runCatching {
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }
            resolved?.activityInfo?.packageName?.takeIf { it.isNotBlank() && it != "android" }?.let {
                packages.add(it)
            }
        }

        runCatching {
            val allHomes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }
            allHomes.forEach { info ->
                val name = info.activityInfo?.packageName
                if (!name.isNullOrBlank() && name != "android") {
                    packages.add(name)
                }
            }
        }

        return packages
    }

    companion object {
        const val DEFAULT_OBSIDIAN_PACKAGE = "md.obsidian"
        private const val EXIT_DEDUP_MS = 1_500L
        private const val PENDING_EXIT_REOPEN_MIN_AWAY_MS = 250L
        private const val COLD_START_REPLAY_WINDOW_MS = 15_000L
        private const val LAUNCHER_CACHE_TTL_MS = 60_000L
        private const val BOUNCE_WINDOW_MS = 60_000L

        fun isTransientSystemPackage(pkg: String): Boolean {
            if (pkg == "com.android.systemui" || pkg == "android") return true
            if (pkg.contains("inputmethod", ignoreCase = true)) return true
            if (pkg.contains("keyboard", ignoreCase = true)) return true
            if (pkg.contains("honeyboard", ignoreCase = true)) return true
            if (pkg.contains("swiftkey", ignoreCase = true)) return true
            if (pkg.contains("permissioncontroller", ignoreCase = true)) return true
            if (pkg.contains("packageinstaller", ignoreCase = true)) return true
            if (pkg == "com.samsung.android.app.cocktailbarservice") return true
            return false
        }
    }
}
