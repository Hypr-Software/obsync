package com.hypr.obsync.sync

import android.content.Context
import androidx.work.WorkManager
import com.hypr.obsync.data.prefs.ObsyncSettings

/**
 * Obsync does not schedule background work: sync is driven entirely by the AccessibilityService
 * and in-app actions, which call [SyncOrchestrator.performSync] directly. This object only exists
 * to cancel work enqueued by older app versions that still scheduled periodic/ETag/immediate jobs.
 */
object SyncScheduler {
    private const val UNIQUE_IMMEDIATE_WORK = "obsync_immediate_sync"
    private const val UNIQUE_PERIODIC_WORK = "obsync_periodic_sync"
    private const val UNIQUE_REMOTE_ETAG_WORK = "obsync_remote_etag_check"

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
