package com.example.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper

tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

sealed class GitHubAuthOutcome {
    data class Success(
        val firebaseUid: String,
        val accessToken: String,
        val email: String?,
        val displayName: String?,
        val avatarUrl: String?,
    ) : GitHubAuthOutcome()

    data class AccountCollision(
        val email: String?,
        val message: String,
        val hasSignedInFirebaseUser: Boolean,
    ) : GitHubAuthOutcome()

    data class Cancelled(val message: String) : GitHubAuthOutcome()
    data class Unavailable(
        val message: String,
        val reasonCode: String,
    ) : GitHubAuthOutcome()

    data class Error(val message: String) : GitHubAuthOutcome()
}

interface FirebaseGitHubAuthManager {
    fun isFirebaseSignedIn(): Boolean

    fun isGitHubProviderLinked(): Boolean

    fun currentFirebaseUid(): String

    suspend fun consumePendingAuthResult(): GitHubAuthOutcome?

    suspend fun signInWithGitHub(activity: Activity): GitHubAuthOutcome

    suspend fun linkGitHubToCurrentUser(activity: Activity): GitHubAuthOutcome

    suspend fun signInWithGoogleAndLinkGitHub(activity: Activity): GitHubAuthOutcome

    suspend fun reauthenticateGitHub(activity: Activity): GitHubAuthOutcome

    suspend fun signOut()
}
