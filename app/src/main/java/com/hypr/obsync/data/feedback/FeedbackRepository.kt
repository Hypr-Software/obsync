package com.hypr.obsync.data.feedback

import android.content.Context
import com.hypr.obsync.BuildConfig
import com.hypr.obsync.auth.isValidOAuthBaseUrl
import com.hypr.obsync.auth.normalizeOAuthBaseUrl
import com.hypr.obsync.config.DistributionConfig
import com.hypr.obsync.data.ObsyncNetworkDefaults
import com.hypr.obsync.security.PlayIntegrityHelper
import com.squareup.moshi.Moshi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.io.IOException

sealed class FeedbackSubmitResult {
    data object Success : FeedbackSubmitResult()
    data object NotConfigured : FeedbackSubmitResult()
    data object NetworkError : FeedbackSubmitResult()
    data class ServerError(val code: Int) : FeedbackSubmitResult()
}

interface FeedbackRepository {
    val isConfigured: Boolean

    suspend fun submit(
        type: FeedbackType,
        title: String,
        description: String,
        diagnostics: FeedbackDiagnostics?,
    ): FeedbackSubmitResult
}

class DefaultFeedbackRepository(
    baseUrl: String = BuildConfig.OAUTH_FUNCTION_BASE_URL,
    private val okHttpClient: OkHttpClient = ObsyncNetworkDefaults.okHttpClient,
    private val moshi: Moshi = ObsyncNetworkDefaults.moshi,
    private val context: Context? = null,
) : FeedbackRepository {

    private val normalizedBaseUrl: String = normalizeOAuthBaseUrl(baseUrl)

    override val isConfigured: Boolean
        get() = !DistributionConfig.isGitHubDist && isValidOAuthBaseUrl(normalizedBaseUrl) && api != null

    private val api: FeedbackApi? by lazy {
        if (DistributionConfig.isGitHubDist || !isValidOAuthBaseUrl(normalizedBaseUrl)) {
            return@lazy null
        }
        runCatching {
            val client = if (context != null) {
                okHttpClient.newBuilder()
                    .addInterceptor(PlayIntegrityHelper.createOkHttpInterceptor(context))
                    .build()
            } else {
                okHttpClient
            }
            Retrofit.Builder()
                .baseUrl(normalizedBaseUrl)
                .client(client)
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()
                .create(FeedbackApi::class.java)
        }.getOrNull()
    }

    override suspend fun submit(
        type: FeedbackType,
        title: String,
        description: String,
        diagnostics: FeedbackDiagnostics?,
    ): FeedbackSubmitResult = withContext(Dispatchers.IO) {
        val service = api ?: return@withContext FeedbackSubmitResult.NotConfigured
        val payload = FeedbackValidator.sanitizeRequest(
            title = title,
            description = description,
            diagnostics = diagnostics,
        )
        try {
            val response = when (type) {
                FeedbackType.FEATURE -> service.submitFeature(payload)
                FeedbackType.BUG -> service.submitBugReport(payload)
            }
            if (response.isSuccessful && response.body()?.ok != false) {
                FeedbackSubmitResult.Success
            } else {
                FeedbackSubmitResult.ServerError(response.code())
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: IOException) {
            FeedbackSubmitResult.NetworkError
        } catch (_: Throwable) {
            FeedbackSubmitResult.ServerError(0)
        }
    }
}
