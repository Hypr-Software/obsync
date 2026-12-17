package com.hypr.obsync.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import com.hypr.obsync.BuildConfig
import com.hypr.obsync.R
import com.hypr.obsync.config.DistributionConfig
import com.hypr.obsync.data.github.ExchangeRequest
import com.hypr.obsync.data.github.GitHubRepository
import com.hypr.obsync.data.github.OAuthTokenApi
import com.hypr.obsync.data.github.OAuthTokenResponse
import com.hypr.obsync.data.github.RefreshRequest
import com.hypr.obsync.data.prefs.AuthMethod
import com.hypr.obsync.data.prefs.ObsyncPreferences
import com.hypr.obsync.security.PlayIntegrityHelper
import com.hypr.obsync.telemetry.TelemetryClient
import com.squareup.moshi.Moshi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.UUID
import java.util.concurrent.TimeUnit

const val OAUTH_REDIRECT_URI = "obsync://auth/callback"

private const val GITHUB_AUTHORIZE_URL = "https://github.com/login/oauth/authorize"
private const val OAUTH_SCOPE = "repo read:user user:email"

internal fun normalizeOAuthConfigValue(raw: String): String =
    raw.trim().trim('"', '\'').trim()

internal fun normalizeOAuthBaseUrl(raw: String): String =
    normalizeOAuthConfigValue(raw).let { trimmed ->
        if (trimmed.isNotEmpty() && !trimmed.endsWith("/")) "$trimmed/" else trimmed
    }

internal fun isPlaceholderOAuthConfigValue(raw: String): Boolean {
    val value = normalizeOAuthConfigValue(raw)
    return value.isBlank() ||
        value.contains("DEFAULT_VALUE", ignoreCase = true) ||
        value.startsWith("YOUR_", ignoreCase = true) ||
        value.startsWith("REPLACE_", ignoreCase = true) ||
        value.contains("PLACEHOLDER", ignoreCase = true) ||
        value.equals("CHANGEME", ignoreCase = true)
}

internal fun isValidGitHubClientId(rawClientId: String): Boolean {
    val id = normalizeOAuthConfigValue(rawClientId)
    return !isPlaceholderOAuthConfigValue(id) &&
        id.length >= 8 &&
        id.none { it.isWhitespace() } &&
        !id.all { it.isDigit() }
}

internal fun isValidOAuthBaseUrl(rawUrl: String): Boolean {
    val url = normalizeOAuthBaseUrl(rawUrl)
    return !isPlaceholderOAuthConfigValue(url) &&
        (url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)) &&
        url.none { it.isWhitespace() }
}

internal fun buildGitHubAuthorizeUri(clientId: String, state: String): Uri =
    Uri.parse(GITHUB_AUTHORIZE_URL).buildUpon()
        .appendQueryParameter("client_id", normalizeOAuthConfigValue(clientId))
        .appendQueryParameter("redirect_uri", OAUTH_REDIRECT_URI)
        .appendQueryParameter("scope", OAUTH_SCOPE)
        .appendQueryParameter("state", state)
        .build()

tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

sealed class GitHubAuthOutcome {
    data class Success(
        val username: String,
        val displayName: String?,
        val email: String?,
        val avatarUrl: String?,
    ) : GitHubAuthOutcome()

    data class Cancelled(val message: String) : GitHubAuthOutcome()

    data class Error(val message: String) : GitHubAuthOutcome()
}

interface GitHubOAuthManager {
    val isConfigured: Boolean
        get() = true

    fun beginSignIn(activity: Activity)

    /**
     * Consumes an OAuth redirect. Returns null when [uri] is not an Obsync auth
     * callback, so callers can ignore unrelated deep links.
     */
    suspend fun handleRedirect(uri: Uri): GitHubAuthOutcome?

    /** Silently refreshes the access token via the stored refresh token. */
    suspend fun refreshAccessToken(): Result<String>

    /**
     * Refreshes the access token after [failedAccessToken] was rejected by the remote.
     * Reuses an already-rotated token if another refresh replaced [failedAccessToken].
     */
    suspend fun refreshAccessToken(failedAccessToken: String): Result<String> = refreshAccessToken()

    suspend fun signOut()
}

fun createGitHubOAuthManager(
    context: Context,
    preferences: ObsyncPreferences,
    gitHubRepository: GitHubRepository,
    telemetryClient: TelemetryClient? = null,
    okHttpClient: OkHttpClient = com.hypr.obsync.data.ObsyncNetworkDefaults.okHttpClient,
    moshi: Moshi = com.hypr.obsync.data.ObsyncNetworkDefaults.moshi,
): GitHubOAuthManager = DefaultGitHubOAuthManager(
    appContext = context.applicationContext,
    preferences = preferences,
    gitHubRepository = gitHubRepository,
    telemetryClient = telemetryClient,
    clientId = BuildConfig.GITHUB_OAUTH_CLIENT_ID,
    tokenBaseUrl = BuildConfig.OAUTH_FUNCTION_BASE_URL,
    okHttpClient = okHttpClient,
    moshi = moshi,
)

class DefaultGitHubOAuthManager(
    private val appContext: Context,
    private val preferences: ObsyncPreferences,
    private val gitHubRepository: GitHubRepository,
    private val telemetryClient: TelemetryClient? = null,
    private val clientId: String,
    private val tokenBaseUrl: String,
    private val okHttpClient: OkHttpClient = com.hypr.obsync.data.ObsyncNetworkDefaults.okHttpClient,
    private val moshi: Moshi = com.hypr.obsync.data.ObsyncNetworkDefaults.moshi,
) : GitHubOAuthManager {

    private val normalizedClientId: String = normalizeOAuthConfigValue(clientId)
    private val normalizedBaseUrl: String = normalizeOAuthBaseUrl(tokenBaseUrl)

    override val isConfigured: Boolean
        get() = !DistributionConfig.isGitHubDist &&
            isValidGitHubClientId(normalizedClientId) &&
            isValidOAuthBaseUrl(normalizedBaseUrl) &&
            tokenApi != null

    private val tokenApi: OAuthTokenApi? by lazy {
        if (DistributionConfig.isGitHubDist || !isValidOAuthBaseUrl(normalizedBaseUrl)) {
            return@lazy null
        }
        runCatching {
            val attestedClient = okHttpClient.newBuilder()
                .addInterceptor(PlayIntegrityHelper.createOkHttpInterceptor(appContext))
                .build()
            Retrofit.Builder()
                .baseUrl(normalizedBaseUrl)
                .client(attestedClient)
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()
                .create(OAuthTokenApi::class.java)
        }.getOrNull()
    }

    private var pendingState: String? = null
    private val refreshMutex = Mutex()
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun beginSignIn(activity: Activity) {
        if (!isConfigured) {
            pendingState = null
            refreshScope.launch { preferences.savePendingOAuthState("", 0L) }
            telemetryClient?.recordError(
                eventType = "auth_error",
                message = appContext.getString(R.string.error_oauth_not_configured),
                context = mapOf("method" to "github_oauth", "reason" to "oauth_not_configured"),
            )
            return
        }
        val state = UUID.randomUUID().toString()
        val nowMs = System.currentTimeMillis()
        pendingState = state
        refreshScope.launch { preferences.savePendingOAuthState(state, nowMs) }
        val uri = buildGitHubAuthorizeUri(clientId = normalizedClientId, state = state)
        runCatching {
            CustomTabsIntent.Builder().build().launchUrl(activity, uri)
        }.onFailure { err ->
            pendingState = null
            refreshScope.launch { preferences.savePendingOAuthState("", 0L) }
            telemetryClient?.recordError(
                eventType = "auth_error",
                message = err.localizedMessage ?: "Failed launching GitHub sign-in browser",
                throwable = err,
                context = mapOf("method" to "github_oauth", "reason" to "custom_tab_launch_failed"),
            )
        }
    }

    override suspend fun handleRedirect(uri: Uri): GitHubAuthOutcome? {
        if (uri.scheme != "obsync" || uri.host != "auth") return null
        val state = uri.getQueryParameter("state")
        val persisted = preferences.consumePendingOAuthState()
        val inMemoryState = pendingState
        pendingState = null

        val matchesInMemory = !state.isNullOrBlank() && state == inMemoryState
        val matchesPersisted = !state.isNullOrBlank() &&
            persisted != null &&
            persisted.first == state &&
            (System.currentTimeMillis() - persisted.second) in 0..OAUTH_STATE_TTL_MS

        if (!matchesInMemory && !matchesPersisted) {
            return GitHubAuthOutcome.Error(appContext.getString(R.string.error_oauth_state_invalid))
        }

        val code = uri.getQueryParameter("code")
        if (code.isNullOrBlank()) {
            return GitHubAuthOutcome.Cancelled(appContext.getString(R.string.auth_cancelled_message))
        }

        val api = tokenApi ?: return GitHubAuthOutcome.Error(
            appContext.getString(R.string.error_oauth_not_configured),
        )

        return try {
            val exchange = api.exchange(
                ExchangeRequest(code = code, redirectUri = OAUTH_REDIRECT_URI),
            )
            val tokens = exchange.bodyOrNull() ?: return exchange.errorOutcome()
            gitHubRepository.completeOAuthSignIn(
                token = tokens.accessToken,
                refreshToken = tokens.refreshToken,
                expiresInSeconds = tokens.expiresIn,
                fallbackEmail = null,
                fallbackName = null,
                fallbackAvatar = null,
            ).fold(
                onSuccess = { user ->
                    GitHubAuthOutcome.Success(
                        username = user.login,
                        displayName = user.name,
                        email = user.email,
                        avatarUrl = user.avatarUrl,
                    )
                },
                onFailure = { err ->
                    GitHubAuthOutcome.Error(err.localizedMessage ?: appContext.getString(R.string.error_profile_verification_failed))
                },
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            GitHubAuthOutcome.Error(err.localizedMessage ?: appContext.getString(R.string.error_github_sign_in_failed))
        }
    }

    override suspend fun refreshAccessToken(): Result<String> =
        refreshAccessTokenInternal(failedAccessToken = null)

    override suspend fun refreshAccessToken(failedAccessToken: String): Result<String> =
        refreshAccessTokenInternal(failedAccessToken = failedAccessToken)

    private suspend fun refreshAccessTokenInternal(failedAccessToken: String?): Result<String> =
        // Execute on an app-scoped supervisor so caller cancellation cannot drop a rotated refresh token
        // between the GitHub HTTP response and persisting it to encrypted preferences.
        refreshScope.async {
            refreshMutex.withLock {
                runCatching {
                    val settingsBefore = preferences.currentSettings()
                    if (!settingsBefore.isSignedIn || settingsBefore.authMethod != AuthMethod.OAUTH) {
                        throw IllegalStateException(appContext.getString(R.string.error_no_refresh_token))
                    }

                    val currentToken = settingsBefore.accessToken
                    if (failedAccessToken != null) {
                        if (currentToken.isNotBlank() && currentToken != failedAccessToken) {
                            return@withLock Result.success(currentToken)
                        }
                    } else {
                        val expiresAt = settingsBefore.tokenExpiresAt
                        if (currentToken.isNotBlank() &&
                            expiresAt > 0L &&
                            System.currentTimeMillis() < expiresAt - TOKEN_REFRESH_MARGIN_MS
                        ) {
                            return@withLock Result.success(currentToken)
                        }
                    }

                    val refreshToken = preferences.getRefreshToken()
                    if (refreshToken.isBlank()) {
                        throw IllegalStateException(appContext.getString(R.string.error_no_refresh_token))
                    }
                    val api = tokenApi ?: throw IllegalStateException(
                        appContext.getString(R.string.error_oauth_not_configured),
                    )
                    val response = api.refresh(RefreshRequest(refreshToken = refreshToken))
                    val tokens = response.bodyOrNull() ?: throw IllegalStateException(
                        appContext.getString(R.string.error_token_refresh_http, response.code()),
                    )
                    // Re-read after the network call so a sign-out during refresh is never overwritten.
                    val settingsAfter = preferences.currentSettings()
                    if (!settingsAfter.isSignedIn || settingsAfter.authMethod != AuthMethod.OAUTH) {
                        throw IllegalStateException(appContext.getString(R.string.error_no_refresh_token))
                    }
                    val saved = preferences.saveGitHubAuth(
                        token = tokens.accessToken,
                        method = AuthMethod.OAUTH,
                        username = settingsAfter.githubUsername,
                        displayName = settingsAfter.githubDisplayName,
                        email = settingsAfter.githubEmail,
                        avatarUrl = settingsAfter.githubAvatarUrl,
                        refreshToken = tokens.refreshToken.ifBlank { refreshToken },
                        tokenExpiresAt = if (tokens.expiresIn > 0) {
                            System.currentTimeMillis() + tokens.expiresIn * 1000L
                        } else {
                            0L
                        },
                    )
                    if (!saved) {
                        throw IllegalStateException(appContext.getString(R.string.error_token_store_failed))
                    }
                    tokens.accessToken
                }
            }
        }.await()

    override suspend fun signOut() {
        preferences.clearGitHubAuth()
    }

    private fun Response<OAuthTokenResponse>.bodyOrNull(): OAuthTokenResponse? {
        val parsed = body()
        return if (isSuccessful && parsed?.accessToken?.isNotBlank() == true) parsed else null
    }

    private fun Response<OAuthTokenResponse>.errorOutcome(): GitHubAuthOutcome.Error {
        val msg = when (code()) {
            401 -> appContext.getString(R.string.error_auth_rejected)
            else -> appContext.getString(R.string.error_token_exchange_http, code())
        }
        telemetryClient?.recordError(
            eventType = "github_oauth_error",
            message = msg,
            context = mapOf("endpoint" to raw().request.url.encodedPath),
        )
        return GitHubAuthOutcome.Error(msg)
    }

    private companion object {
        const val TOKEN_REFRESH_MARGIN_MS = 5 * 60 * 1000L
        const val OAUTH_STATE_TTL_MS = 10 * 60 * 1000L
    }
}
