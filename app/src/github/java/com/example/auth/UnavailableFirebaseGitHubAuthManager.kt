package com.example.auth

import android.app.Activity
import android.content.Context
import com.example.R
import com.example.telemetry.TelemetryClient

/**
 * GitHub distribution build: Firebase Auth is intentionally excluded, so the
 * Firebase-backed sign-in paths report "unavailable". PAT sign-in is unaffected.
 */
fun createFirebaseGitHubAuthManager(
    context: Context,
    telemetryClient: TelemetryClient? = null,
): FirebaseGitHubAuthManager = UnavailableFirebaseGitHubAuthManager(
    unavailableMessage = context.getString(R.string.error_github_auth_unavailable),
)

internal class UnavailableFirebaseGitHubAuthManager(
    private val unavailableMessage: String,
) : FirebaseGitHubAuthManager {

    override fun isFirebaseSignedIn(): Boolean = false

    override fun isGitHubProviderLinked(): Boolean = false

    override fun currentFirebaseUid(): String = ""

    override suspend fun consumePendingAuthResult(): GitHubAuthOutcome? = null

    override suspend fun signInWithGitHub(activity: Activity): GitHubAuthOutcome = unavailable()

    override suspend fun linkGitHubToCurrentUser(activity: Activity): GitHubAuthOutcome = unavailable()

    override suspend fun signInWithGoogleAndLinkGitHub(activity: Activity): GitHubAuthOutcome = unavailable()

    override suspend fun reauthenticateGitHub(activity: Activity): GitHubAuthOutcome = unavailable()

    override suspend fun signOut() = Unit

    private fun unavailable(): GitHubAuthOutcome.Unavailable = GitHubAuthOutcome.Unavailable(
        message = unavailableMessage,
        reasonCode = "not_available",
    )
}
