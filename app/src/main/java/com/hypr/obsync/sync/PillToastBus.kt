package com.hypr.obsync.sync

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.hypr.obsync.R
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

enum class PillToastTone {
    SYNCING,
    NEUTRAL,
    SUCCESS,
    WARNING,
    ERROR,
    OFFLINE,
}

data class PillToastEvent(
    val message: String,
    val tone: PillToastTone,
    val durationMs: Long = 2600L,
    val id: Long = 0L,
    val timestamp: Long = System.currentTimeMillis(),
)

internal interface PillDismissScheduler {
    fun schedule(delayMs: Long, action: () -> Unit)
    fun cancel()
}

private class MainHandlerDismissScheduler : PillDismissScheduler {
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var pending: Runnable? = null

    override fun schedule(delayMs: Long, action: () -> Unit) {
        cancel()
        val runnable = Runnable {
            pending = null
            action()
        }
        pending = runnable
        handler.postDelayed(runnable, delayMs)
    }

    override fun cancel() {
        pending?.let { handler.removeCallbacks(it) }
        pending = null
    }
}

/**
 * Process-wide singleton managing the single active pill notification state and auto-dismiss timer.
 * All state mutations execute synchronously under [stateLock] so rapid cross-thread transitions
 * (e.g. SYNCING -> SUCCESS) never create a transient null gap or race a pending auto-dismiss.
 */
object PillToastBus {
    private val stateLock = Any()
    private val nextEventId = AtomicLong(1L)

    private val _events = MutableSharedFlow<PillToastEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<PillToastEvent> = _events.asSharedFlow()

    private val _activeToast = MutableStateFlow<PillToastEvent?>(null)
    val activeToast: StateFlow<PillToastEvent?> = _activeToast.asStateFlow()

    val isAppInForeground = MutableStateFlow(false)
    val isObsyncWindowActive = MutableStateFlow(false)
    val isAccessibilityOverlayActive = MutableStateFlow(false)

    private val defaultScheduler: PillDismissScheduler = MainHandlerDismissScheduler()
    private val fallbackToastHandler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    internal var schedulerForTests: PillDismissScheduler? = null

    @Volatile
    internal var clockForTests: (() -> Long)? = null

    @Volatile
    private var appContext: Context? = null

    private fun scheduler(): PillDismissScheduler = schedulerForTests ?: defaultScheduler
    private fun nowMs(): Long = clockForTests?.invoke() ?: System.currentTimeMillis()

    fun setAppInForeground(inForeground: Boolean) {
        synchronized(stateLock) {
            isAppInForeground.value = inForeground
        }
    }

    fun setObsyncWindowActive(active: Boolean) {
        synchronized(stateLock) {
            isObsyncWindowActive.value = active
        }
    }

    /**
     * Clears foreground suppression when Accessibility confirms focus moved to an external app,
     * eliminating the race where TYPE_WINDOW_STATE_CHANGED arrives before MainActivity.ON_PAUSE.
     */
    fun onExternalAppFocused(clearAppForeground: Boolean) {
        synchronized(stateLock) {
            isObsyncWindowActive.value = false
            if (clearAppForeground) {
                isAppInForeground.value = false
            }
        }
    }

    fun emit(
        context: Context,
        message: String,
        tone: PillToastTone,
        durationMs: Long = defaultDurationFor(tone),
    ): Boolean {
        appContext = context.applicationContext
        val shouldShowFallbackToast = emitInternal(
            message = message,
            tone = tone,
            durationMs = durationMs,
        ) ?: return false

        if (shouldShowFallbackToast) {
            val appContext = context.applicationContext
            fallbackToastHandler.post {
                val suppressed = synchronized(stateLock) {
                    isAppInForeground.value || isObsyncWindowActive.value || isAccessibilityOverlayActive.value
                }
                if (!suppressed) {
                    Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
                }
            }
        }
        return true
    }

    /**
     * Returns null if suppressed, false if active without needing a fallback Android Toast,
     * or true if a fallback Android Toast should be shown.
     */
    internal fun emitInternal(
        message: String,
        tone: PillToastTone,
        durationMs: Long = defaultDurationFor(tone),
    ): Boolean? = synchronized(stateLock) {
        val current = _activeToast.value
        val isActiveSyncing = current?.tone == PillToastTone.SYNCING
        val isTerminalTone = tone == PillToastTone.SUCCESS ||
            tone == PillToastTone.WARNING ||
            tone == PillToastTone.ERROR ||
            tone == PillToastTone.OFFLINE
        // Never drop updates or the final outcome of a pill that is already visible on screen,
        // otherwise a loading pill would freeze or vanish abruptly when the user switches apps.
        val continuesVisibleSync = isActiveSyncing && (tone == PillToastTone.SYNCING || isTerminalTone)
        if ((isAppInForeground.value || isObsyncWindowActive.value) && !continuesVisibleSync) {
            return@synchronized null
        }

        if (current != null && current.message == message && current.tone == tone) {
            // Keep the exact same active event/id so in-place animations stay completely steady
            // and callers that pre-emit SYNCING before SyncOrchestrator don't duplicate events.
            scheduleDismissLocked(current.id, durationMs)
            return@synchronized false
        }

        val event = PillToastEvent(
            message = message,
            tone = tone,
            durationMs = durationMs,
            id = nextEventId.getAndIncrement(),
            timestamp = nowMs(),
        )
        _activeToast.value = event
        scheduleDismissLocked(event.id, durationMs)
        _events.tryEmit(event)

        !isAccessibilityOverlayActive.value && message.isNotBlank()
    }

    /**
     * Extends or resets the auto-dismiss deadline for [eventId] if it is still the active toast.
     * Used by the overlay when deferring an outcome briefly to respect a minimum syncing dwell.
     */
    fun rescheduleDismiss(eventId: Long, delayFromNowMs: Long) {
        synchronized(stateLock) {
            if (_activeToast.value?.id == eventId) {
                scheduleDismissLocked(eventId, delayFromNowMs)
            }
        }
    }

    /**
     * Resolves a visible loading pill to a terminal outcome so it can never disappear without
     * showing success or failure. No-op when the active toast is not syncing.
     */
    fun resolveSyncing(
        message: String,
        tone: PillToastTone = PillToastTone.ERROR,
    ) {
        synchronized(stateLock) {
            val current = _activeToast.value ?: return
            if (current.tone != PillToastTone.SYNCING) return
            val durationMs = defaultDurationFor(tone)
            val event = PillToastEvent(
                message = message,
                tone = tone,
                durationMs = durationMs,
                id = nextEventId.getAndIncrement(),
                timestamp = nowMs(),
            )
            _activeToast.value = event
            scheduleDismissLocked(event.id, durationMs)
            _events.tryEmit(event)
        }
    }

    fun dismiss() {
        synchronized(stateLock) {
            clearActiveLocked()
        }
    }

    /**
     * Dismisses the active pill only if it is currently showing SYNCING.
     * Used when a background check discovers there are no changes to show.
     */
    fun dismissSyncing() {
        synchronized(stateLock) {
            if (_activeToast.value?.tone == PillToastTone.SYNCING) {
                clearActiveLocked()
            }
        }
    }

    private fun scheduleDismissLocked(eventId: Long, durationMs: Long) {
        scheduler().cancel()
        if (durationMs <= 0L) return
        scheduler().schedule(durationMs) {
            synchronized(stateLock) {
                val current = _activeToast.value
                if (current?.id != eventId) return@schedule
                if (current.tone == PillToastTone.SYNCING) {
                    val timedOut = PillToastEvent(
                        message = appContext?.getString(R.string.sync_pill_timed_out) ?: "Sync timed out",
                        tone = PillToastTone.ERROR,
                        durationMs = defaultDurationFor(PillToastTone.ERROR),
                        id = nextEventId.getAndIncrement(),
                        timestamp = nowMs(),
                    )
                    _activeToast.value = timedOut
                    scheduleDismissLocked(timedOut.id, timedOut.durationMs)
                    _events.tryEmit(timedOut)
                } else {
                    _activeToast.value = null
                }
            }
        }
    }

    private fun clearActiveLocked() {
        scheduler().cancel()
        _activeToast.value = null
    }

    internal const val SYNCING_SAFETY_TIMEOUT_MS = 180_000L

    internal fun defaultDurationFor(tone: PillToastTone): Long = when (tone) {
        PillToastTone.SYNCING -> SYNCING_SAFETY_TIMEOUT_MS
        PillToastTone.WARNING, PillToastTone.ERROR -> 3_400L
        PillToastTone.OFFLINE, PillToastTone.SUCCESS, PillToastTone.NEUTRAL -> 2_600L
    }
}
