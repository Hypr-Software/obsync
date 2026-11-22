package com.example.telemetry

import android.os.Build
import com.example.BuildConfig
import com.example.data.local.TelemetryEventEntity
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

sealed class IngestResult {
    data object Success : IngestResult()
    data class RetryableFailure(val statusCode: Int?, val reason: String) : IngestResult()
    data class DropBatchFailure(val statusCode: Int, val reason: String) : IngestResult()
    data class AuthFailure(val statusCode: Int, val reason: String) : IngestResult()
    data object NotConfigured : IngestResult()
}

class BetterStackIngestClient(
    private val hostProvider: () -> String = { BuildConfig.BETTER_STACK_HOST },
    private val tokenProvider: () -> String = { BuildConfig.BETTER_STACK_TOKEN },
    private val okHttpClient: OkHttpClient = defaultHttpClient(),
    private val moshi: Moshi = Moshi.Builder().build(),
) {
    private val mapType = Types.newParameterizedType(
        Map::class.java,
        String::class.java,
        Any::class.java,
    )
    private val listType = Types.newParameterizedType(List::class.java, mapType)
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(mapType)
    private val listAdapter = moshi.adapter<List<Map<String, Any?>>>(listType)

    fun isConfigured(): Boolean {
        val host = normalizeHost(hostProvider())
        val token = tokenProvider().trim()
        return host.isNotBlank() &&
            token.isNotBlank() &&
            !host.contains("DEFAULT_VALUE", ignoreCase = true) &&
            !token.contains("DEFAULT_VALUE", ignoreCase = true)
    }

    fun sendBatch(
        events: List<TelemetryEventEntity>,
        installId: String,
    ): IngestResult {
        if (events.isEmpty()) return IngestResult.Success
        val host = normalizeHost(hostProvider())
        val token = tokenProvider().trim()
        if (host.isBlank() ||
            token.isBlank() ||
            host.contains("DEFAULT_VALUE", ignoreCase = true) ||
            token.contains("DEFAULT_VALUE", ignoreCase = true)
        ) {
            return IngestResult.NotConfigured
        }

        val payloadObjects = events.map { event ->
            val parsedContext = runCatching {
                if (event.contextJson.isNotBlank() && event.contextJson != "{}") {
                    mapAdapter.fromJson(event.contextJson).orEmpty()
                } else {
                    emptyMap()
                }
            }.getOrDefault(emptyMap())

            buildMap<String, Any?> {
                put("dt", event.dtUtc)
                put("level", event.level)
                put("message", event.message)
                put("event_type", event.eventType)
                put("service", "obsync-android")
                put("install_id", installId)
                put("app_version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                put("build_type", if (BuildConfig.DEBUG) "debug" else "release")
                put("os_version", "Android ${Build.VERSION.RELEASE ?: "unknown"} (API ${Build.VERSION.SDK_INT})")
                put("device_model", "${Build.MANUFACTURER.orEmpty()} ${Build.MODEL.orEmpty()}".trim())
                if (event.codeLocation.isNotBlank()) {
                    put("code_location", event.codeLocation)
                }
                if (event.stackTrace.isNotBlank()) {
                    put("stack_trace", event.stackTrace)
                }
                if (parsedContext.isNotEmpty()) {
                    put("context", parsedContext)
                }
            }
        }

        val jsonPayload = listAdapter.toJson(payloadObjects)
        val body = jsonPayload.toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url("https://$host/")
            .post(body)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("Content-Type", "application/json")
            .build()

        return try {
            okHttpClient.newCall(request).execute().use { response ->
                val code = response.code
                when {
                    response.isSuccessful -> IngestResult.Success
                    code == 401 || code == 403 -> IngestResult.AuthFailure(
                        statusCode = code,
                        reason = "Better Stack rejected token (HTTP $code)",
                    )
                    code == 400 || code == 406 || code == 413 -> IngestResult.DropBatchFailure(
                        statusCode = code,
                        reason = "Better Stack rejected payload (HTTP $code)",
                    )
                    code == 429 || code >= 500 -> IngestResult.RetryableFailure(
                        statusCode = code,
                        reason = "Better Stack temporary failure (HTTP $code)",
                    )
                    else -> IngestResult.DropBatchFailure(
                        statusCode = code,
                        reason = "Better Stack unexpected HTTP $code",
                    )
                }
            }
        } catch (io: IOException) {
            IngestResult.RetryableFailure(
                statusCode = null,
                reason = io.localizedMessage ?: "Network I/O error",
            )
        }
    }

    private fun normalizeHost(rawHost: String): String {
        return rawHost.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .trimEnd('/')
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun formatUtcIso8601(timestampMs: Long = System.currentTimeMillis()): String {
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            sdf.timeZone = TimeZone.getTimeZone("UTC")
            return sdf.format(Date(timestampMs))
        }

        private fun defaultHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build()
        }
    }
}
