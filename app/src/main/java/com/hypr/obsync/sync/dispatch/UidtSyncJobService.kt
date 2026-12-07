package com.hypr.obsync.sync.dispatch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Build
import com.hypr.obsync.ObsyncApplication
import com.hypr.obsync.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Android 14+ User-Initiated Data Transfer (UIDT) [JobService].
 * Strictly used for user-initiated transfers (manual sync, pull, push, clone).
 */
class UidtSyncJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        if (params == null) return false
        val app = applicationContext as? ObsyncApplication ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                ensureNotificationChannel()
                val notification = Notification.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_pill_check)
                    .setContentTitle(getString(R.string.app_name))
                    .setContentText(getString(R.string.repo_loading_syncing))
                    .setOngoing(true)
                    .build()
                setNotification(
                    params,
                    NOTIFICATION_ID,
                    notification,
                    JOB_END_NOTIFICATION_POLICY_REMOVE,
                )
            }
        }
        val kindName = params.extras.getString(EXTRA_TRANSFER_KIND)
            ?: TransferKind.USER_INITIATED_MANUAL_SYNC.name
        val kind = runCatching { TransferKind.valueOf(kindName) }
            .getOrDefault(TransferKind.USER_INITIATED_MANUAL_SYNC)

        activeJob = scope.launch {
            runCatching {
                app.container.syncOrchestrator.performSync(
                    trigger = kind.toSyncTrigger(),
                    showPillToast = false,
                )
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        activeJob?.cancel()
        activeJob = null
        return false
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.app_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        nm.createNotificationChannel(channel)
    }

    companion object {
        const val JOB_ID_USER_TRANSFER = 3401
        const val EXTRA_TRANSFER_KIND = "transfer_kind"
        private const val CHANNEL_ID = "obsync_user_transfers"
        private const val NOTIFICATION_ID = 3402
    }
}
