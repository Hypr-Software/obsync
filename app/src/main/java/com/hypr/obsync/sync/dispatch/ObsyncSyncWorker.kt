package com.hypr.obsync.sync.dispatch

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.hypr.obsync.ObsyncApplication
import com.hypr.obsync.data.local.SyncOutcome

class ObsyncSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? ObsyncApplication ?: return Result.failure()
        val kindName = inputData.getString(KEY_TRANSFER_KIND)
            ?: TransferKind.BACKGROUND_DEFERRED_PUSH.name
        val kind = runCatching { TransferKind.valueOf(kindName) }
            .getOrDefault(TransferKind.BACKGROUND_DEFERRED_PUSH)
        val checkStatusFirst = inputData.getBoolean(KEY_CHECK_STATUS_FIRST, false)
        val dirtyGeneration = inputData.getLong(KEY_DIRTY_GENERATION, -1L)

        val reason = inputData.getString(KEY_REASON).orEmpty()
        val isScreenOffPush = kind == TransferKind.BACKGROUND_DEFERRED_PUSH && reason == "screen_off"

        val result = runCatching {
            if (kind == TransferKind.BACKGROUND_DEFERRED_PUSH) {
                if (isScreenOffPush) {
                    app.container.obsidianWatcher.onScreenOffBackgroundStarted()
                }
                val res = app.container.syncOrchestrator.performOptimisticExitPush(
                    showPillToast = false,
                    checkStatusIfUncertain = checkStatusFirst,
                    capturedDirtyGeneration = dirtyGeneration.takeIf { it >= 0L },
                )
                if (isScreenOffPush) {
                    app.container.obsidianWatcher.onScreenOffBackgroundCompleted(res)
                }
                res
            } else {
                app.container.syncOrchestrator.performSync(
                    trigger = kind.toSyncTrigger(),
                    showPillToast = false,
                )
            }
        }.onFailure {
            if (isScreenOffPush) {
                app.container.obsidianWatcher.onScreenOffBackgroundCompleted(null)
            }
        }.getOrNull() ?: return Result.retry()

        return when {
            result.outcome == SyncOutcome.FAILED && runAttemptCount < MAX_RETRIES -> Result.retry()
            else -> Result.success()
        }
    }

    companion object {
        const val KEY_TRANSFER_KIND = "transfer_kind"
        const val KEY_REASON = "reason"
        const val KEY_CHECK_STATUS_FIRST = "check_status_first"
        const val KEY_DIRTY_GENERATION = "dirty_generation"
        const val UNIQUE_DEFERRED_PUSH_WORK = "obsync_deferred_push"
        const val UNIQUE_USER_TRANSFER_WORK = "obsync_user_transfer"
        private const val MAX_RETRIES = 2
    }
}
