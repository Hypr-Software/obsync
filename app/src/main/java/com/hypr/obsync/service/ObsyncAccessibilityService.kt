package com.hypr.obsync.service

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import com.hypr.obsync.ObsyncApplication
import com.hypr.obsync.sync.ObsidianWatcherCoordinator
import com.hypr.obsync.sync.PillToastBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class ObsyncAccessibilityService : AccessibilityService() {

    private var serviceScope: CoroutineScope? = null
    private var screenStateReceiverRegistered = false

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val watcher = (applicationContext as? ObsyncApplication)
                ?.container
                ?.obsidianWatcher
                ?: return
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    watcher.onScreenOff()
                }

                Intent.ACTION_USER_PRESENT -> {
                    watcher.onDeviceUnlocked()
                }

                Intent.ACTION_SCREEN_ON -> {
                    val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                    if (keyguardManager?.isKeyguardLocked == false) {
                        watcher.onDeviceUnlocked()
                    }
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        serviceScope = scope

        PillToastBus.isAccessibilityOverlayActive.value = true
        SingletonPillOverlay.attach(this)

        if (!screenStateReceiverRegistered) {
            runCatching {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_USER_PRESENT)
                    addAction(Intent.ACTION_SCREEN_ON)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(screenStateReceiver, filter, RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    registerReceiver(screenStateReceiver, filter)
                }
                screenStateReceiverRegistered = true
            }.onFailure { err ->
                (applicationContext as? ObsyncApplication)?.container?.telemetryClient?.recordError(
                    eventType = "watcher_error",
                    message = err.localizedMessage ?: "Failed registering screen state receiver",
                    throwable = err,
                )
            }
        }

        val app = applicationContext as? ObsyncApplication
        if (app != null) {
            scope.launch {
                app.container.preferences.settingsFlow.collectLatest { settings ->
                    app.container.obsidianWatcher.updateSettings(settings)
                }
            }
            scope.launch {
                app.container.dao.observeActiveVault()
                    .map { vault ->
                        Triple(
                            vault?.localPath.orEmpty(),
                            vault?.hasUnpushedCommits == true,
                            vault?.lastCommitSha.orEmpty(),
                        ) to (vault != null)
                    }
                    .distinctUntilChanged()
                    .collectLatest { (details, hasVault) ->
                        app.container.obsidianWatcher.updateActiveVaultState(
                            hasVault = hasVault,
                            localPath = details.first,
                            hasUnpushedCommits = details.second,
                            lastCommitSha = details.third,
                        )
                    }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        runCatching {
            if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
            val pkg = event.packageName?.toString()?.trim().orEmpty()
            if (pkg.isEmpty()) return

            val watcher = (applicationContext as? ObsyncApplication)?.container?.obsidianWatcher

            if (pkg == packageName) {
                PillToastBus.setObsyncWindowActive(true)
            } else if (!ObsidianWatcherCoordinator.isTransientSystemPackage(pkg)) {
                val isObsidian = watcher?.isTargetPackage(pkg) == true
                if (isObsidian || event.isFullScreen) {
                    PillToastBus.onExternalAppFocused(clearAppForeground = true)
                } else {
                    PillToastBus.onExternalAppFocused(clearAppForeground = false)
                }
            }

            watcher?.onWindowStateChanged(pkg)
        }.onFailure { err ->
            (applicationContext as? ObsyncApplication)?.container?.telemetryClient?.recordError(
                eventType = "watcher_error",
                message = err.localizedMessage ?: "Accessibility event dispatch failed",
                throwable = err,
            )
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        PillToastBus.isAccessibilityOverlayActive.value = false
        PillToastBus.setObsyncWindowActive(false)
        SingletonPillOverlay.detach(this)
        (applicationContext as? ObsyncApplication)
            ?.container
            ?.obsidianWatcher
            ?.onServiceDisconnected()

        if (screenStateReceiverRegistered) {
            runCatching { unregisterReceiver(screenStateReceiver) }
            screenStateReceiverRegistered = false
        }
        serviceScope?.cancel()
        serviceScope = null
        super.onDestroy()
    }

    companion object {
        fun isEnabled(context: Context): Boolean {
            val expectedComponent = ComponentName(context, ObsyncAccessibilityService::class.java)
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            return enabledServices.split(':')
                .mapNotNull { ComponentName.unflattenFromString(it) }
                .any { it == expectedComponent }
        }
    }
}
