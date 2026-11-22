package com.example.telemetry

import android.content.Context
import com.example.data.local.TelemetryDao
import com.example.data.local.TelemetryEventEntity
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

class TelemetryClient(
    private val context: Context,
    private val telemetryDao: TelemetryDao,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueMutex = Mutex()
    private val moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java),
    )

    private val lastSessionHeartbeatMs = AtomicLong(0L)

    fun initialize() {
        scope.launch {
            runCatching {
                val pendingCrash = CrashReporter.consumePendingCrash(context)
                if (pendingCrash != null) {
                    val contextMap = mapOf(
                        "thread" to pendingCrash.threadName,
                        "exception_class" to pendingCrash.exceptionClass,
                    )
                    enqueueInternal(
                        createdAtMs = pendingCrash.createdAtMs,
                        dtUtc = pendingCrash.dtUtc,
                        level = "fatal",
                        eventType = "unhandled_crash",
                        message = "${pendingCrash.exceptionClass}: ${pendingCrash.message}",
                        codeLocation = pendingCrash.codeLocation,
                        stackTrace = pendingCrash.stackTrace,
                        context = contextMap,
                    )
                }
                if (telemetryDao.count() > 0) {
                    TelemetryScheduler.enqueueUpload(context)
                }
            }
        }
    }

    fun recordSessionHeartbeat(
        isSignedIn: Boolean,
        masterEnabled: Boolean,
        watcherEnabled: Boolean,
        hasVault: Boolean,
    ) {
        val now = System.currentTimeMillis()
        val prev = lastSessionHeartbeatMs.get()
        if (prev != 0L && now - prev < SESSION_HEARTBEAT_THROTTLE_MS) {
            return
        }
        if (!lastSessionHeartbeatMs.compareAndSet(prev, now)) {
            return
        }
        recordEvent(
            eventType = "app_session",
            level = "info",
            message = "App session active",
            context = mapOf(
                "is_signed_in" to isSignedIn,
                "master_enabled" to masterEnabled,
                "watcher_enabled" to watcherEnabled,
                "has_vault" to hasVault,
            ),
            codeLocation = "MainActivity.onResume",
        )
    }

    fun recordEvent(
        eventType: String,
        level: String = "info",
        message: String,
        context: Map<String, Any?> = emptyMap(),
        codeLocation: String? = null,
        explicitSecrets: List<String> = emptyList(),
    ) {
        val resolvedLocation = codeLocation ?: CodeLocationResolver.resolveFromCurrentStack()
        val now = System.currentTimeMillis()
        scope.launch {
            runCatching {
                enqueueInternal(
                    createdAtMs = now,
                    dtUtc = BetterStackIngestClient.formatUtcIso8601(now),
                    level = level,
                    eventType = eventType,
                    message = PrivacyScrubber.scrub(message, extraSecrets = explicitSecrets),
                    codeLocation = resolvedLocation,
                    stackTrace = "",
                    context = PrivacyScrubber.scrubContext(context, extraSecrets = explicitSecrets),
                )
            }
        }
    }

    fun recordError(
        eventType: String,
        message: String,
        throwable: Throwable? = null,
        level: String = "error",
        context: Map<String, Any?> = emptyMap(),
        codeLocation: String? = null,
        explicitSecrets: List<String> = emptyList(),
    ) {
        val resolvedLocation = codeLocation ?: when {
            throwable != null -> CodeLocationResolver.resolveFromThrowable(throwable)
            else -> CodeLocationResolver.resolveFromCurrentStack()
        }
        val stack = throwable?.let {
            PrivacyScrubber.scrub(
                CodeLocationResolver.formatStackTrace(it),
                extraSecrets = explicitSecrets,
                maxLength = 6_000,
            )
        }.orEmpty()
        val enrichedContext = LinkedHashMap<String, Any?>(context.size + 1).apply {
            putAll(context)
            if (throwable != null) {
                put("exception_class", throwable::class.java.name)
            }
        }
        val now = System.currentTimeMillis()
        scope.launch {
            runCatching {
                enqueueInternal(
                    createdAtMs = now,
                    dtUtc = BetterStackIngestClient.formatUtcIso8601(now),
                    level = level,
                    eventType = eventType,
                    message = PrivacyScrubber.scrub(message, extraSecrets = explicitSecrets),
                    codeLocation = resolvedLocation,
                    stackTrace = stack,
                    context = PrivacyScrubber.scrubContext(enrichedContext, extraSecrets = explicitSecrets),
                )
            }
        }
    }

    private suspend fun enqueueInternal(
        createdAtMs: Long,
        dtUtc: String,
        level: String,
        eventType: String,
        message: String,
        codeLocation: String,
        stackTrace: String,
        context: Map<String, Any?>,
    ) {
        queueMutex.withLock {
            val serializedContext = if (context.isEmpty()) "{}" else mapAdapter.toJson(context)
            telemetryDao.insert(
                TelemetryEventEntity(
                    createdAtMs = createdAtMs,
                    dtUtc = dtUtc,
                    level = level,
                    eventType = eventType,
                    message = message,
                    codeLocation = codeLocation,
                    stackTrace = stackTrace,
                    contextJson = serializedContext,
                ),
            )
            val total = telemetryDao.count()
            if (total > MAX_QUEUE_SIZE) {
                telemetryDao.pruneOldest(total - MAX_QUEUE_SIZE)
            }
        }
        TelemetryScheduler.enqueueUpload(this@TelemetryClient.context)
    }

    companion object {
        private const val MAX_QUEUE_SIZE = 1_000
        private const val SESSION_HEARTBEAT_THROTTLE_MS = 5 * 60 * 1000L
    }
}
