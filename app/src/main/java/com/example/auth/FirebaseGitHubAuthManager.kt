package com.example.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.example.R
import com.example.telemetry.TelemetryClient
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthCredential
import com.google.firebase.auth.OAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private const val TAG = "FirebaseGitHubAuth"
private const val GITHUB_PROVIDER_ID = "github.com"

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

class FirebaseGitHubAuthManager(
    private val appContext: Context,
    private val telemetryClient: TelemetryClient? = null,
    private val appCheckGate: AppCheckAuthGate = FirebaseAppCheckAuthGate(),
    private val unavailableMessageProvider: () -> String = {
        appContext.getString(R.string.error_github_auth_unavailable)
    },
) {

    private val auth: FirebaseAuth
        get() = Firebase.auth

    private fun buildGitHubProvider(): OAuthProvider {
        return OAuthProvider.newBuilder(GITHUB_PROVIDER_ID)
            .addCustomParameter("allow_signup", "true")
            .build()
    }

    fun isFirebaseSignedIn(): Boolean = auth.currentUser != null

    fun isGitHubProviderLinked(): Boolean =
        auth.currentUser?.providerData?.any { it.providerId == GITHUB_PROVIDER_ID } == true

    fun currentFirebaseUid(): String = auth.currentUser?.uid.orEmpty()

    /**
     * Checks firebaseAuth.pendingAuthResult in onCreate() / onStart() so Chrome Custom Tab
     * sign-in results are never dropped if Android destroys the Activity while backgrounded.
     * Runs a post-check App Check attestation on success so no unverified session slips through.
     */
    suspend fun consumePendingAuthResult(): GitHubAuthOutcome? =
        consumePendingAuthResultInternal(skipPostCheck = false)

    private suspend fun consumePendingAuthResultInternal(skipPostCheck: Boolean): GitHubAuthOutcome? {
        val pendingTask = try {
            auth.pendingAuthResult
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            return null
        } ?: return null

        return try {
            val result = pendingTask.awaitTaskResult()
            val mapped = mapAuthResult(result)
            if (mapped is GitHubAuthOutcome.Success && !skipPostCheck) {
                val blocked = requireAttestation("pending_result")
                if (blocked != null) {
                    withContext(NonCancellable) {
                        runCatching { auth.signOut() }
                    }
                    return blocked
                }
            }
            mapped
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            mapAuthException(e)
        }
    }

    suspend fun signInWithGitHub(activity: Activity): GitHubAuthOutcome =
        signInWithGitHubInternal(activity, skipPreFlight = false)

    private suspend fun signInWithGitHubInternal(
        activity: Activity,
        skipPreFlight: Boolean,
    ): GitHubAuthOutcome {
        if (!skipPreFlight) {
            requireAttestation("sign_in")?.let { return it }
        }
        val pending = consumePendingAuthResultInternal(skipPostCheck = true)
        if (pending != null) return pending

        return try {
            val result = auth
                .startActivityForSignInWithProvider(activity, buildGitHubProvider())
                .awaitTaskResult()
            mapAuthResult(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            mapAuthException(e)
        }
    }

    /**
     * Links GitHub to an already signed-in Firebase account using startActivityForLinkWithProvider.
     */
    suspend fun linkGitHubToCurrentUser(activity: Activity): GitHubAuthOutcome =
        linkGitHubToCurrentUserInternal(activity, skipPreFlight = false)

    private suspend fun linkGitHubToCurrentUserInternal(
        activity: Activity,
        skipPreFlight: Boolean,
    ): GitHubAuthOutcome {
        if (!skipPreFlight) {
            requireAttestation("link")?.let { return it }
        }
        val user = auth.currentUser
            ?: return GitHubAuthOutcome.Error("Sign in to your existing account first before linking GitHub.")
        return try {
            val result = user
                .startActivityForLinkWithProvider(activity, buildGitHubProvider())
                .awaitTaskResult()
            mapAuthResult(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            mapAuthException(e)
        }
    }

    /**
     * Signs in via Google Credential Manager when a FirebaseAuthUserCollisionException occurs
     * without an active Firebase session, then immediately links the GitHub provider.
     */
    suspend fun signInWithGoogleAndLinkGitHub(activity: Activity): GitHubAuthOutcome {
        requireAttestation("google_link")?.let { return it }

        val credentialManager = CredentialManager.create(activity)
        val webClientId = try {
            activity.getString(R.string.default_web_client_id)
        } catch (err: Exception) {
            telemetryClient?.recordError(
                eventType = "firebase_auth_error",
                message = "Missing default_web_client_id for Google Sign-In link",
                throwable = err,
            )
            return GitHubAuthOutcome.Error("Sign-in configuration is incomplete.")
        }

        val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = webClientId).build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        return try {
            val credential = credentialManager.getCredential(activity, request).credential
            if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
                auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).awaitTaskResult()
                linkGitHubToCurrentUserInternal(activity, skipPreFlight = true)
            } else {
                telemetryClient?.recordError(
                    eventType = "firebase_auth_error",
                    message = "Unexpected credential type returned by Google Sign-In",
                    context = mapOf("credential_type" to credential.type),
                )
                GitHubAuthOutcome.Error("Unexpected credential type returned by Google Sign-In.")
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "Google Sign-In cancelled during account linking: ${e.message}", e)
            GitHubAuthOutcome.Cancelled("Google Sign-In cancelled.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            classifyFirebaseAuthUnavailableReason(e)?.let { reason ->
                recordBlockedTelemetry(stage = "google_link_exchange", reason = reason)
                return unavailableOutcome(reason)
            }
            Log.e(TAG, "Google Sign-In + GitHub link failed", e)
            telemetryClient?.recordError(
                eventType = "firebase_auth_error",
                message = e.localizedMessage ?: "Google Sign-In + GitHub link failed",
                throwable = e,
            )
            GitHubAuthOutcome.Error(e.localizedMessage ?: "Failed signing in with Google to link GitHub.")
        }
    }

    /**
     * Refreshes an expired or revoked GitHub OAuth access token via currentUser.reauthenticateWithProvider.
     */
    suspend fun reauthenticateGitHub(activity: Activity): GitHubAuthOutcome {
        requireAttestation("reauthenticate")?.let { return it }

        val user = auth.currentUser
            ?: return signInWithGitHubInternal(activity, skipPreFlight = true)
        if (!isGitHubProviderLinked()) {
            return linkGitHubToCurrentUserInternal(activity, skipPreFlight = true)
        }

        return try {
            val result = user
                .startActivityForReauthenticateWithProvider(activity, buildGitHubProvider())
                .awaitTaskResult()
            mapAuthResult(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseAuthException) {
            Log.w(TAG, "Reauthentication returned ${e.errorCode}: ${e.message}", e)
            if (e.errorCode == "ERROR_USER_MISMATCH" || e.errorCode == "ERROR_USER_NOT_FOUND") {
                signInWithGitHubInternal(activity, skipPreFlight = true)
            } else {
                mapAuthException(e)
            }
        } catch (e: Exception) {
            mapAuthException(e)
        }
    }

    suspend fun signOut() {
        withContext(NonCancellable) {
            runCatching {
                CredentialManager.create(appContext).clearCredentialState(ClearCredentialStateRequest())
            }.onFailure { e ->
                Log.w(TAG, "Failed clearing Credential Manager state: ${e.message}")
            }
            runCatching {
                auth.signOut()
            }.onFailure { e ->
                Log.w(TAG, "Failed signing out of Firebase Auth: ${e.message}")
            }
        }
    }

    private suspend fun requireAttestation(stage: String): GitHubAuthOutcome.Unavailable? {
        return when (val gateResult = appCheckGate.verifyAttestation(forceRefresh = false)) {
            AppCheckGateResult.Verified -> null
            is AppCheckGateResult.Rejected -> {
                recordBlockedTelemetry(stage = stage, reason = gateResult.reasonCode)
                unavailableOutcome(gateResult.reasonCode)
            }
        }
    }

    private fun recordBlockedTelemetry(stage: String, reason: String) {
        telemetryClient?.recordEvent(
            eventType = "app_check_gate_blocked",
            level = "warn",
            message = "Firebase GitHub auth blocked",
            context = mapOf(
                "stage" to stage,
                "reason" to reason,
            ),
        )
    }

    private fun unavailableOutcome(reasonCode: String): GitHubAuthOutcome.Unavailable =
        GitHubAuthOutcome.Unavailable(
            message = unavailableMessageProvider(),
            reasonCode = reasonCode,
        )

    private fun mapAuthResult(result: AuthResult): GitHubAuthOutcome {
        val oauthCredential = result.credential as? OAuthCredential
        val accessToken = oauthCredential?.accessToken.orEmpty()
        val user = result.user ?: auth.currentUser
        if (accessToken.isBlank()) {
            return GitHubAuthOutcome.Error(
                "GitHub sign-in completed, but no access token was returned.",
            )
        }
        return GitHubAuthOutcome.Success(
            firebaseUid = user?.uid.orEmpty(),
            accessToken = accessToken,
            email = user?.email,
            displayName = user?.displayName,
            avatarUrl = user?.photoUrl?.toString(),
        )
    }

    private fun mapAuthException(e: Exception): GitHubAuthOutcome {
        return when (e) {
            is FirebaseAuthUserCollisionException -> {
                telemetryClient?.recordEvent(
                    eventType = "firebase_auth_collision",
                    level = "warn",
                    message = "Firebase account collision during GitHub OAuth",
                    context = mapOf("has_signed_in_user" to (auth.currentUser != null)),
                )
                val emailText = e.email?.takeIf { it.isNotBlank() }
                val message = if (emailText != null) {
                    "An account with $emailText already exists using another sign-in method. Link GitHub to that account to continue."
                } else {
                    "This GitHub email is already linked to another sign-in method. Sign in with your existing account to link GitHub."
                }
                GitHubAuthOutcome.AccountCollision(
                    email = emailText,
                    message = message,
                    hasSignedInFirebaseUser = auth.currentUser != null,
                )
            }
            is FirebaseAuthException -> {
                val code = e.errorCode
                val msg = e.localizedMessage ?: "GitHub authentication failed ($code)."
                if (code == "ERROR_WEB_CONTEXT_CANCELED" ||
                    code == "ERROR_USER_CANCELLED" ||
                    msg.contains("cancel", ignoreCase = true)
                ) {
                    GitHubAuthOutcome.Cancelled("GitHub sign-in cancelled.")
                } else {
                    val unavailableReason = classifyFirebaseAuthUnavailableReason(e)
                    if (unavailableReason != null) {
                        recordBlockedTelemetry(stage = "auth_exchange", reason = unavailableReason)
                        unavailableOutcome(unavailableReason)
                    } else {
                        telemetryClient?.recordError(
                            eventType = "firebase_auth_error",
                            message = msg,
                            throwable = e,
                            context = mapOf("error_code" to code),
                        )
                        GitHubAuthOutcome.Error(msg)
                    }
                }
            }
            else -> {
                val msg = e.localizedMessage ?: "GitHub sign-in failed."
                if (msg.contains("cancel", ignoreCase = true)) {
                    GitHubAuthOutcome.Cancelled("GitHub sign-in cancelled.")
                } else {
                    val unavailableReason = classifyFirebaseAuthUnavailableReason(e)
                    if (unavailableReason != null) {
                        recordBlockedTelemetry(stage = "auth_exchange", reason = unavailableReason)
                        unavailableOutcome(unavailableReason)
                    } else {
                        telemetryClient?.recordError(
                            eventType = "firebase_auth_error",
                            message = msg,
                            throwable = e,
                        )
                        GitHubAuthOutcome.Error(msg)
                    }
                }
            }
        }
    }
}
