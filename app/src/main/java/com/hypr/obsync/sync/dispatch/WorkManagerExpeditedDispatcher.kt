package com.hypr.obsync.sync.dispatch

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

class WorkManagerExpeditedDispatcher(
    private val context: Context,
) : BackgroundSyncDispatcher {

    override fun userInitiatedStrategyKind(): DispatcherStrategyKind =
        DispatcherStrategyKind.WORK_MANAGER_EXPEDITED

    override fun dispatchUserInitiatedTransfer(kind: TransferKind): TransferDispatchResult {
        val scheduled = runCatching {
            val request = OneTimeWorkRequestBuilder<ObsyncSyncWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .setInputData(
                    workDataOf(
                        ObsyncSyncWorker.KEY_TRANSFER_KIND to kind.name,
                    ),
                )
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(
                    ObsyncSyncWorker.UNIQUE_USER_TRANSFER_WORK,
                    ExistingWorkPolicy.REPLACE,
                    request,
                )
            true
        }.getOrDefault(false)

        return TransferDispatchResult(
            strategy = DispatcherStrategyKind.WORK_MANAGER_EXPEDITED,
            scheduled = scheduled,
        )
    }

    override fun dispatchDeferredPush(
        delayMs: Long,
        reason: String,
        checkStatusFirst: Boolean,
        dirtyGeneration: Long,
    ): TransferDispatchResult {
        val scheduled = runCatching {
            val clampedDelayMs = delayMs.coerceAtLeast(0L)
            val builder = OneTimeWorkRequestBuilder<ObsyncSyncWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .setInputData(
                    workDataOf(
                        ObsyncSyncWorker.KEY_TRANSFER_KIND to TransferKind.BACKGROUND_DEFERRED_PUSH.name,
                        ObsyncSyncWorker.KEY_REASON to reason,
                        ObsyncSyncWorker.KEY_CHECK_STATUS_FIRST to checkStatusFirst,
                        ObsyncSyncWorker.KEY_DIRTY_GENERATION to dirtyGeneration,
                    ),
                )
            if (clampedDelayMs > 0L) {
                builder.setInitialDelay(clampedDelayMs, TimeUnit.MILLISECONDS)
            } else {
                // Immediate dirty screen-off push runs expedited with safe quota fallback.
                builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }
            WorkManager.getInstance(context)
                .enqueueUniqueWork(
                    ObsyncSyncWorker.UNIQUE_DEFERRED_PUSH_WORK,
                    ExistingWorkPolicy.REPLACE,
                    builder.build(),
                )
            true
        }.getOrDefault(false)

        return TransferDispatchResult(
            strategy = DispatcherStrategyKind.WORK_MANAGER_EXPEDITED,
            scheduled = scheduled,
        )
    }

    override fun cancelDeferredPush() {
        runCatching {
            WorkManager.getInstance(context)
                .cancelUniqueWork(ObsyncSyncWorker.UNIQUE_DEFERRED_PUSH_WORK)
        }
    }
}
