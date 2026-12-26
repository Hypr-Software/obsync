package com.hypr.obsync.config

import com.hypr.obsync.BuildConfig

/**
 * Single source of truth for Play vs. GitHub (offline/no-Firebase) distribution behavior.
 *
 * Flip `BuildConfig.IS_GITHUB_DIST` to `true` in the `github` product flavor
 * (see handoff notes) to disable OAuth proxy sign-in, telemetry uploads,
 * Play Integrity requests, and Cloud Function feedback submission.
 */
object DistributionConfig {
    const val GITHUB_ISSUES_URL = "https://github.com/Hypr-Software/obsync/issues/new"

    val isGitHubDist: Boolean
        get() = BuildConfig.IS_GITHUB_DIST

    val isBackendEnabled: Boolean
        get() = !BuildConfig.IS_GITHUB_DIST &&
            BuildConfig.OAUTH_FUNCTION_BASE_URL.trim().let {
                it.startsWith("https://", ignoreCase = true) &&
                    !it.contains("DEFAULT_VALUE", ignoreCase = true)
            }

    val isOAuthEnabled: Boolean
        get() = isBackendEnabled &&
            BuildConfig.GITHUB_OAUTH_CLIENT_ID.trim().let {
                it.length >= 8 &&
                    !it.contains("DEFAULT_VALUE", ignoreCase = true)
            }
}
