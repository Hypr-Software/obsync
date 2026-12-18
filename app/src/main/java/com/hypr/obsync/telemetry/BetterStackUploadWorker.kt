package com.hypr.obsync.telemetry

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hypr.obsync.ObsyncApplication
import com.hypr.obsync.config.DistributionConfig
import com.hypr.obsync.data.local.ObsyncDatabase
import com.hypr.obsync.data.prefs.DataStoreObsyncPreferences
import java.util.concurrent.TimeUnit

class BetterStackUploadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (DistributionConfig.isGitHubDist) {
            return Result.success()
        }
        val app = applicationContext as? ObsyncApplication
        val database = app?.container?.database ?: ObsyncDatabase.getInstance(applicationContext)
        val preferences = app?.container?.preferences ?: DataStoreObsyncPreferences(applicationContext)
        val telemetryDao = database.telemetryDao()
        val attestedClient = com.hypr.obsync.data.ObsyncNetworkDefaults.okHttpClient.newBuilder()
            .addInterceptor(com.hypr.obsync.security.PlayIntegrityHelper.createOkHttpInterceptor(applicationContext))
            .build()
        val ingestClient = BetterStackIngestClient(
            proxyBaseUrlProvider = { com.hypr.obsync.BuildConfig.OAUTH_FUNCTION_BASE_URL },
            okHttpClient = attestedClient,
        )

        if (!ingestClient.isConfigured()) {
            return Result.success()
        }

        val installId = preferences.getOrCreateTelemetryInstallId()

        while (!isStopped) {
            val batch = telemetryDao.getBatch(BATCH_SIZE)
            if (batch.isEmpty()) {
                return Result.success()
            }

            val ids = batch.map { it.id }
            when (ingestClient.sendBatch(batch, installId)) {
                is IngestResult.Success -> {
                    telemetryDao.deleteByIds(ids)
                }

                is IngestResult.DropBatchFailure -> {
                    telemetryDao.deleteByIds(ids)
                }

                is IngestResult.RetryableFailure -> {
                    val exceededIds = batch.filter { it.retryCount + 1 >= MAX_RETRY_ATTEMPTS }.map { it.id }
                    val retryIds = batch.filter { it.retryCount + 1 < MAX_RETRY_ATTEMPTS }.map { it.id }
                    if (exceededIds.isNotEmpty()) {
                        telemetryDao.deleteByIds(exceededIds)
                    }
                    if (retryIds.isNotEmpty()) {
                        telemetryDao.incrementRetryCount(retryIds)
                        return Result.retry()
                    }
                }

                is IngestResult.AuthFailure -> {
                    return Result.failure()
                }

                is IngestResult.NotConfigured -> {
                    return Result.success()
                }
            }
        }
        return Result.success()
    }

    companion object {
        private const val BATCH_SIZE = 50
        private const val MAX_RETRY_ATTEMPTS = 8
    }
}

object TelemetryScheduler {
    private const val UNIQUE_UPLOAD_WORK = "obsync_better_stack_upload"

    fun enqueueUpload(context: Context) {
        if (DistributionConfig.isGitHubDist) return
        runCatching {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<BetterStackUploadWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    30L,
                    TimeUnit.SECONDS,
                )
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_UPLOAD_WORK,
                ExistingWorkPolicy.KEEP,
                request,
            )
        }
    }
}
