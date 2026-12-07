package com.hypr.obsync.sync.dispatch

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.PersistableBundle
import androidx.annotation.RequiresApi

/**
 * Android 14+ (API 34+) strategy that routes user-initiated heavy transfers (manual sync, pull,
 * push, clone) to [JobScheduler] User-Initiated Data Transfer (UIDT) jobs, falling back cleanly
 * to [WorkManagerExpeditedDispatcher] if scheduling is denied or unavailable.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class Api34UidtDispatcher(
    private val context: Context,
    private val fallback: WorkManagerExpeditedDispatcher,
) : BackgroundSyncDispatcher {

    override fun userInitiatedStrategyKind(): DispatcherStrategyKind =
        DispatcherStrategyKind.API34_UIDT

    override fun dispatchUserInitiatedTransfer(kind: TransferKind): TransferDispatchResult {
        val scheduled = runCatching {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return@runCatching false
            val component = ComponentName(context, UidtSyncJobService::class.java)
            val extras = PersistableBundle().apply {
                putString(UidtSyncJobService.EXTRA_TRANSFER_KIND, kind.name)
            }
            val networkRequest = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val info = JobInfo.Builder(UidtSyncJobService.JOB_ID_USER_TRANSFER, component)
                .setUserInitiated(true)
                .setRequiredNetwork(networkRequest)
                .setEstimatedNetworkBytes(ESTIMATED_DOWNLOAD_BYTES, ESTIMATED_UPLOAD_BYTES)
                .setExtras(extras)
                .build()
            scheduler.schedule(info) == JobScheduler.RESULT_SUCCESS
        }.getOrDefault(false)

        return if (scheduled) {
            TransferDispatchResult(
                strategy = DispatcherStrategyKind.API34_UIDT,
                scheduled = true,
            )
        } else {
            fallback.dispatchUserInitiatedTransfer(kind)
        }
    }

    override fun dispatchDeferredPush(
        delayMs: Long,
        reason: String,
        checkStatusFirst: Boolean,
        dirtyGeneration: Long,
    ): TransferDispatchResult = fallback.dispatchDeferredPush(
        delayMs = delayMs,
        reason = reason,
        checkStatusFirst = checkStatusFirst,
        dirtyGeneration = dirtyGeneration,
    )

    override fun cancelDeferredPush() {
        fallback.cancelDeferredPush()
    }

    companion object {
        private const val ESTIMATED_DOWNLOAD_BYTES = 2L * 1024L * 1024L
        private const val ESTIMATED_UPLOAD_BYTES = 512L * 1024L
    }
}
