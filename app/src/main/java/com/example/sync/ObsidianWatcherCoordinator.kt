package com.example.sync

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.PowerManager
import com.example.data.local.SyncOutcome
import com.example.data.local.SyncTrigger
import com.example.data.prefs.ObsyncSettings
import com.example.git.GitSyncResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Process-wide singleton coordinating Obsidian open/quit/home/app-switch/screen-off/unlock detection.
 * Emits the SYNCING pill synchronously on the main thread the instant Obsidian opens so the user
 * never waits for DataStore/Room reads or an in-flight syncMutex before getting visual feedback.
 */
class ObsidianWatcherCoordinator(
    private val context: Context,
    private val syncOrchestrator: SyncOrchestrator,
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
    private var masterEnabled = false
    private var watcherEnabled = true
    private var isSignedIn = false
    private var vaultStateLoaded = false
    private var hasActiveVault = false

    @Volatile
    private var targetPackage = DEFAULT_OBSIDIAN_PACKAGE

    private var sessionState = SessionState.IDLE
    private var pendingIsHomeExit = false
    private var leftObsidianAtMs = 0L
    private var exitJob: Job? = null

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
            masterEnabled = settings.masterEnabled
            watcherEnabled = settings.watcherEnabled
            isSignedIn = settings.isSignedIn
            targetPackage = settings.obsidianPackageName.ifBlank { DEFAULT_OBSIDIAN_PACKAGE }

            if (!masterEnabled || !watcherEnabled) {
                pendingPackageBeforeSettings = null
                resetSessionLocked()
                PillToastBus.dismissIfSyncing()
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
                PillToastBus.dismissIfSyncing()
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
            if (!isDeviceInteractive() || isKeyguardLocked()) return@launch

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
                lastOpenSyncMs = 0L
                if (masterEnabled && watcherEnabled) {
                    val now = System.currentTimeMillis()
                    if (now - lastExitSyncMs >= EXIT_DEDUP_MS) {
                        lastExitSyncMs = now
                        triggerSyncLocked(
                            trigger = SyncTrigger.OBSIDIAN_EXIT,
                            showPillToast = false,
                            fromScreenOff = true,
                        )
                    }
                }
            } else if (syncJob?.isActive == true && activeRun?.trigger == SyncTrigger.OBSIDIAN_EXIT) {
                activeRun?.fromScreenOff = true
                screenOffSyncOutcome = ScreenOffSyncOutcome.IN_PROGRESS
                revealScreenOffResultOnCompletion = false
            }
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

            flushUnlockToastIfReadyLocked(aboutToOpenObsidian = unlockingIntoObsidian)

            if (unlockingIntoObsidian) {
                PillToastBus.onExternalAppFocused(clearAppForeground = true)
                handleObsidianFocusedLocked(System.currentTimeMillis())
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
                        message = "Synced in background",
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
                        message = "Background sync failed",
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
                        message = "Saving changes...",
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

        when (sessionState) {
            SessionState.PENDING_EXIT -> {
                sessionState = SessionState.OBSIDIAN_ACTIVE
                val awayMs = now - leftObsidianAtMs
                if (awayMs >= PENDING_EXIT_REOPEN_MIN_AWAY_MS &&
                    now - lastOpenSyncMs >= OPEN_DEDUP_MS
                ) {
                    lastOpenSyncMs = now
                    triggerSyncLocked(
                        trigger = SyncTrigger.OBSIDIAN_OPEN,
                        showPillToast = true,
                    )
                }
            }

            SessionState.OBSIDIAN_ACTIVE -> {
                // Duplicate window-state event while Obsidian is already active: ignore.
            }

            SessionState.IDLE -> {
                sessionState = SessionState.OBSIDIAN_ACTIVE
                if (now - lastOpenSyncMs >= OPEN_DEDUP_MS) {
                    lastOpenSyncMs = now
                    triggerSyncLocked(
                        trigger = SyncTrigger.OBSIDIAN_OPEN,
                        showPillToast = true,
                    )
                }
            }
        }
    }

    private suspend fun handleOtherPackageFocusedLocked(pkg: String, now: Long) {
        if (sessionState == SessionState.IDLE) return

        val isHome = isHomeLauncherPackage(pkg)
        if (isHome) {
            if (sessionState == SessionState.OBSIDIAN_ACTIVE) {
                leftObsidianAtMs = now
                scheduleExitLocked(
                    delayMs = HOME_EXIT_SETTLE_MS,
                    isHomeExit = true,
                )
            }
        } else {
            if (sessionState == SessionState.OBSIDIAN_ACTIVE ||
                (sessionState == SessionState.PENDING_EXIT && pendingIsHomeExit)
            ) {
                if (sessionState == SessionState.OBSIDIAN_ACTIVE) {
                    leftObsidianAtMs = now
                }
                scheduleExitLocked(
                    delayMs = APP_SWITCH_EXIT_DELAY_MS,
                    isHomeExit = false,
                )
            }
        }
    }

    private fun scheduleExitLocked(
        delayMs: Long,
        isHomeExit: Boolean,
    ) {
        exitJob?.cancel()
        sessionState = SessionState.PENDING_EXIT
        pendingIsHomeExit = isHomeExit

        exitJob = scope.launch {
            delay(delayMs)
            exitJob = null
            pendingIsHomeExit = false
            if (sessionState == SessionState.PENDING_EXIT && masterEnabled && watcherEnabled) {
                sessionState = SessionState.IDLE
                lastOpenSyncMs = 0L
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
                    )
                }
            }
        }
    }

    private fun triggerSyncLocked(
        trigger: SyncTrigger,
        showPillToast: Boolean,
        fromScreenOff: Boolean = false,
    ) {
        if (vaultStateLoaded && !hasActiveVault) {
            return
        }

        if (!NetworkMonitor.isOnline(context)) {
            pendingOfflineTrigger = trigger
            pendingOfflineFromScreenOff = fromScreenOff
            ensureReconnectCallbackRegistered()
            if (fromScreenOff) {
                screenOffSyncOutcome = ScreenOffSyncOutcome.OFFLINE
                revealScreenOffResultOnCompletion = false
            } else if (showPillToast && isDeviceInteractive() && !isKeyguardLocked()) {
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
            } else if (showPillToast && PillToastBus.activeToast.value?.tone != PillToastTone.SYNCING) {
                emitInitialSyncingPillLocked(trigger)
            }
            return
        }

        val exitCurrentlyShowingSyncing = trigger == SyncTrigger.OBSIDIAN_OPEN &&
            syncJob?.isActive == true &&
            currentRun?.trigger == SyncTrigger.OBSIDIAN_EXIT &&
            PillToastBus.activeToast.value?.tone == PillToastTone.SYNCING

        // Show the SYNCING pill synchronously before dispatching to Dispatchers.IO or waiting on
        // syncMutex so Obsidian open feedback appears on the very first frame.
        if (showPillToast && !fromScreenOff && isSignedIn && !exitCurrentlyShowingSyncing) {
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
                syncResult = syncOrchestrator.performSync(
                    trigger = trigger,
                    showPillToast = showPillToast,
                )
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
                        PillToastBus.dismissIfSyncing()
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

    private fun emitInitialSyncingPillLocked(trigger: SyncTrigger) {
        val message = trigger.initialSyncingMessage()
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
                    message = if (synced) "Synced in background" else "Background sync failed",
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
        // Fast path: the vast majority of launcher package names contain "launcher", which avoids
        // a PackageManager binder round-trip on the main thread for every app-switch event.
        if (pkg.contains("launcher", ignoreCase = true)) return true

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
        private const val OPEN_DEDUP_MS = 1_000L
        private const val EXIT_DEDUP_MS = 1_500L
        private const val HOME_EXIT_SETTLE_MS = 650L
        private const val APP_SWITCH_EXIT_DELAY_MS = 10_000L
        private const val PENDING_EXIT_REOPEN_MIN_AWAY_MS = 250L
        private const val COLD_START_REPLAY_WINDOW_MS = 5_000L
        private const val LAUNCHER_CACHE_TTL_MS = 60_000L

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
