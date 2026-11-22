package com.example.telemetry

import android.content.Context
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import java.io.File

@JsonClass(generateAdapter = true)
data class PendingCrashReport(
    val createdAtMs: Long,
    val dtUtc: String,
    val threadName: String,
    val exceptionClass: String,
    val message: String,
    val codeLocation: String,
    val stackTrace: String,
)

object CrashReporter {
    private const val CRASH_FILE_NAME = "pending_crash.json"

    private val moshi = Moshi.Builder().build()
    private val adapter = moshi.adapter(PendingCrashReport::class.java)

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val appContext = context.applicationContext
            val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    writeCrashSynchronously(appContext, thread, throwable)
                }
                previousHandler?.uncaughtException(thread, throwable)
            }
            installed = true
        }
    }

    fun consumePendingCrash(context: Context): PendingCrashReport? {
        val crashFile = File(context.applicationContext.filesDir, CRASH_FILE_NAME)
        if (!crashFile.exists()) return null
        return runCatching {
            val content = crashFile.readText()
            crashFile.delete()
            adapter.fromJson(content)
        }.getOrElse {
            runCatching { crashFile.delete() }
            null
        }
    }

    private fun writeCrashSynchronously(
        context: Context,
        thread: Thread,
        throwable: Throwable,
    ) {
        val now = System.currentTimeMillis()
        val rawMessage = throwable.message ?: throwable::class.java.simpleName
        val report = PendingCrashReport(
            createdAtMs = now,
            dtUtc = BetterStackIngestClient.formatUtcIso8601(now),
            threadName = thread.name,
            exceptionClass = throwable::class.java.name,
            message = PrivacyScrubber.scrub(rawMessage),
            codeLocation = CodeLocationResolver.resolveFromThrowable(throwable),
            stackTrace = PrivacyScrubber.scrub(
                CodeLocationResolver.formatStackTrace(throwable),
                maxLength = 6_000,
            ),
        )
        val crashFile = File(context.filesDir, CRASH_FILE_NAME)
        crashFile.writeText(adapter.toJson(report))
    }
}
