package com.example.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.ObsyncApplication
import com.example.data.local.SyncTrigger
import com.example.data.prefs.ObsyncSettings
import kotlinx.coroutines.flow.first

class VaultSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val triggerName = inputData.getString(KEY_TRIGGER) ?: SyncTrigger.MANUAL_SYNC.name
        val trigger = runCatching { SyncTrigger.valueOf(triggerName) }.getOrDefault(SyncTrigger.MANUAL_SYNC)
        val showPillToast = inputData.getBoolean(KEY_SHOW_PILL_TOAST, false)

        val app = applicationContext as? ObsyncApplication ?: return Result.failure()
        val settings = app.container.preferences.settingsFlow.first()
        if (!settings.masterEnabled) return Result.success()

        if (!NetworkMonitor.isOnline(applicationContext)) {
            if (showPillToast) {
                PillToastBus.emit(
                    context = applicationContext,
                    message = "",
                    tone = PillToastTone.OFFLINE,
                )
            }
            return Result.success()
        }

        return try {
            app.container.syncOrchestrator.performSync(
                trigger = trigger,
                showPillToast = showPillToast,
            )
            Result.success()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (err: Throwable) {
            app.container.telemetryClient.recordError(
                eventType = "worker_error",
                message = err.localizedMessage ?: "VaultSyncWorker failed unexpectedly",
                throwable = err,
                context = mapOf("trigger" to trigger.name),
            )
            Result.failure()
        }
    }

    companion object {
        const val KEY_TRIGGER = "trigger"
        const val KEY_SHOW_PILL_TOAST = "show_pill_toast"
    }
}

object SyncScheduler {
    private const val UNIQUE_IMMEDIATE_WORK = "obsync_immediate_sync"
    private const val UNIQUE_PERIODIC_WORK = "obsync_periodic_sync"
    private const val UNIQUE_REMOTE_ETAG_WORK = "obsync_remote_etag_check"

    fun enqueueImmediateSync(
        context: Context,
        trigger: SyncTrigger,
        showPillToast: Boolean,
    ) {
        if (!NetworkMonitor.isOnline(context)) {
            if (showPillToast) {
                PillToastBus.emit(
                    context = context,
                    message = "",
                    tone = PillToastTone.OFFLINE,
                )
            }
            return
        }

        val input = Data.Builder()
            .putString(VaultSyncWorker.KEY_TRIGGER, trigger.name)
            .putBoolean(VaultSyncWorker.KEY_SHOW_PILL_TOAST, showPillToast)
            .build()

        val request = OneTimeWorkRequestBuilder<VaultSyncWorker>()
            .setInputData(input)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            UNIQUE_IMMEDIATE_WORK,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request,
        )
    }

    /**
     * Obsync never schedules periodic background polling or ETag checks.
     * It only wakes up when Obsidian opens, quits, or returns Home.
     * Calling this ensures any previously scheduled background work is cancelled.
     */
    fun updateAllSchedules(context: Context, @Suppress("UNUSED_PARAMETER") settings: ObsyncSettings) {
        cancelAllSyncWork(context)
    }

    fun cancelAllSyncWork(context: Context) {
        val wm = WorkManager.getInstance(context.applicationContext)
        wm.cancelUniqueWork(UNIQUE_IMMEDIATE_WORK)
        wm.cancelUniqueWork(UNIQUE_PERIODIC_WORK)
        wm.cancelUniqueWork(UNIQUE_REMOTE_ETAG_WORK)
    }
}
