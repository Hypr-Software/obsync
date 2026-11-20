package com.hypr.obsync.auth

import com.hypr.obsync.data.prefs.AuthMethod
import com.hypr.obsync.data.prefs.ObsyncPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Returns a valid GitHub access token for the next request.
 *
 * When an OAuth token is still valid but expiring soon, returns it immediately and refreshes
 * in the background so user-facing sync checks are not blocked. Blocks only when the token
 * is missing, already expired, or explicitly rejected with 401 via [refreshAfterUnauthorized].
 */
fun interface TokenProvider {
    suspend fun freshAccessToken(): String?

    suspend fun refreshAfterUnauthorized(failedAccessToken: String): String? = null
}

class DefaultTokenProvider(
    private val preferences: ObsyncPreferences,
    private val oauthManager: GitHubOAuthManager,
    private val refreshScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : TokenProvider {
    private val backgroundRefreshInFlight = AtomicBoolean(false)

    override suspend fun freshAccessToken(): String? {
        val settings = preferences.currentSettings()
        if (!settings.isSignedIn) return null
        if (settings.authMethod != AuthMethod.OAUTH) return settings.accessToken

        val currentToken = settings.accessToken
        val expiresAt = settings.tokenExpiresAt
        val now = System.currentTimeMillis()

        // Block only when we have no token or it is already expired.
        if (currentToken.isBlank() || (expiresAt > 0L && now >= expiresAt)) {
            return oauthManager.refreshAccessToken().getOrNull()
        }

        // Still valid, expiring soon: refresh in parallel without blocking this operation.
        if (expiresAt > 0L && now >= expiresAt - REFRESH_MARGIN_MS) {
            triggerBackgroundRefresh()
        }
        return currentToken
    }

    override suspend fun refreshAfterUnauthorized(failedAccessToken: String): String? {
        val settings = preferences.currentSettings()
        if (!settings.isSignedIn || settings.authMethod != AuthMethod.OAUTH) return null
        if (settings.accessToken.isNotBlank() && settings.accessToken != failedAccessToken) {
            return settings.accessToken
        }
        return oauthManager.refreshAccessToken(failedAccessToken = failedAccessToken).getOrNull()
    }

    private fun triggerBackgroundRefresh() {
        if (!backgroundRefreshInFlight.compareAndSet(false, true)) return
        refreshScope.launch {
            try {
                oauthManager.refreshAccessToken()
            } finally {
                backgroundRefreshInFlight.set(false)
            }
        }
    }

    private companion object {
        const val REFRESH_MARGIN_MS = 5 * 60 * 1000L
    }
}
