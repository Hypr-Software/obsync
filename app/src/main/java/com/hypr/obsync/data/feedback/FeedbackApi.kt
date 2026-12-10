package com.hypr.obsync.data.feedback

import android.os.Build
import com.hypr.obsync.BuildConfig
import com.hypr.obsync.telemetry.PrivacyScrubber
import com.squareup.moshi.JsonClass
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.POST

enum class FeedbackType(val routeKey: String) {
    FEATURE("feature"),
    BUG("bug"),
    ;

    companion object {
        fun fromRouteKey(raw: String): FeedbackType =
            entries.firstOrNull { it.routeKey.equals(raw, ignoreCase = true) } ?: FEATURE
    }
}

/**
 * Endpoints mounted under the existing OAUTH_FUNCTION_BASE_URL host so no
 * additional environment variable is required.
 */
interface FeedbackApi {
    @POST("feedbacks")
    suspend fun submitFeature(@Body body: FeedbackRequest): Response<FeedbackResponse>

    @POST("bugs-report")
    suspend fun submitBugReport(@Body body: FeedbackRequest): Response<FeedbackResponse>
}

@JsonClass(generateAdapter = true)
data class FeedbackRequest(
    val title: String,
    val description: String,
    val diagnostics: FeedbackDiagnostics? = null,
)

@JsonClass(generateAdapter = true)
data class FeedbackDiagnostics(
    val appVersion: String,
    val versionCode: Int,
    val androidVersion: String,
    val apiLevel: Int,
    val deviceManufacturer: String,
    val deviceModel: String,
)

@JsonClass(generateAdapter = true)
data class FeedbackResponse(
    val ok: Boolean = true,
)

data class FeedbackValidationResult(
    val titleError: FeedbackFieldError? = null,
    val descriptionError: FeedbackFieldError? = null,
) {
    val isValid: Boolean
        get() = titleError == null && descriptionError == null
}

enum class FeedbackFieldError {
    TITLE_REQUIRED,
    TITLE_TOO_SHORT,
    TITLE_TOO_LONG,
    DESCRIPTION_REQUIRED,
    DESCRIPTION_TOO_SHORT,
    DESCRIPTION_TOO_LONG,
}

object FeedbackValidator {
    const val TITLE_MIN_LENGTH = 5
    const val TITLE_MAX_LENGTH = 120
    const val DESCRIPTION_MIN_LENGTH = 10
    const val DESCRIPTION_MAX_LENGTH = 4_000

    fun validate(title: String, description: String): FeedbackValidationResult {
        val trimmedTitle = title.trim()
        val trimmedDesc = description.trim()

        val titleError = when {
            trimmedTitle.isEmpty() -> FeedbackFieldError.TITLE_REQUIRED
            trimmedTitle.length < TITLE_MIN_LENGTH -> FeedbackFieldError.TITLE_TOO_SHORT
            trimmedTitle.length > TITLE_MAX_LENGTH -> FeedbackFieldError.TITLE_TOO_LONG
            else -> null
        }
        val descError = when {
            trimmedDesc.isEmpty() -> FeedbackFieldError.DESCRIPTION_REQUIRED
            trimmedDesc.length < DESCRIPTION_MIN_LENGTH -> FeedbackFieldError.DESCRIPTION_TOO_SHORT
            trimmedDesc.length > DESCRIPTION_MAX_LENGTH -> FeedbackFieldError.DESCRIPTION_TOO_LONG
            else -> null
        }
        return FeedbackValidationResult(
            titleError = titleError,
            descriptionError = descError,
        )
    }

    fun sanitizeRequest(
        title: String,
        description: String,
        diagnostics: FeedbackDiagnostics?,
    ): FeedbackRequest {
        val cleanTitle = PrivacyScrubber.scrub(title.trim(), maxLength = TITLE_MAX_LENGTH)
        val cleanDescription = PrivacyScrubber.scrub(description.trim(), maxLength = DESCRIPTION_MAX_LENGTH)
        return FeedbackRequest(
            title = cleanTitle,
            description = cleanDescription,
            diagnostics = diagnostics,
        )
    }
}

object FeedbackDiagnosticsCollector {
    fun collect(): FeedbackDiagnostics = FeedbackDiagnostics(
        appVersion = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        androidVersion = Build.VERSION.RELEASE.orEmpty().ifBlank { "unknown" },
        apiLevel = Build.VERSION.SDK_INT,
        deviceManufacturer = Build.MANUFACTURER.orEmpty().ifBlank { "unknown" },
        deviceModel = Build.MODEL.orEmpty().ifBlank { "unknown" },
    )
}
