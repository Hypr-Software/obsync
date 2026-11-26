package com.example.auth

import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApiNotAvailableException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val TAG = "ObsyncAppCheckGate"
internal const val DEFAULT_APP_CHECK_TIMEOUT_MS = 15_000L

private val UNAVAILABLE_AUTH_ERROR_CODES = mapOf(
    "ERROR_APP_NOT_AUTHORIZED" to "app_not_authorized",
    "ERROR_OPERATION_NOT_ALLOWED" to "operation_not_allowed",
    "ERROR_INVALID_APP_CREDENTIAL" to "invalid_app_credential",
    "ERROR_APP_CHECK_TOKEN_INVALID" to "auth_app_check_rejected",
    "ERROR_INVALID_APP_CHECK_TOKEN" to "auth_app_check_rejected",
    "ERROR_MISSING_APP_CHECK_TOKEN" to "auth_app_check_rejected",
    "ERROR_APP_CHECK_FAILED" to "auth_app_check_rejected",
)

private val APP_CHECK_MESSAGE_MARKERS = listOf(
    "app check",
    "appcheck",
    "app_check_token",
    "missing_app_check",
    "invalid_app_check",
    "firebase_app_check",
    "app attestation failed",
    "attestation failed",
    "play integrity",
    "error code:39",
    "code: 403",
    "http 403",
    "403 forbidden",
)

private val APP_NOT_AUTHORIZED_MARKERS = listOf(
    "not authorized to use firebase authentication",
    "requests from this android client application",
    "app verification",
)

sealed class AppCheckGateResult {
    data object Verified : AppCheckGateResult()
    data class Rejected(val reasonCode: String) : AppCheckGateResult()
}

/**
 * Verifies that a valid Firebase App Check token can be obtained before or after a
 * Firebase-backed GitHub auth flow. Intentionally omits the raw token string from its
 * return value so callers, logs, and telemetry cannot accidentally expose it.
 */
fun interface AppCheckAuthGate {
    suspend fun verifyAttestation(forceRefresh: Boolean): AppCheckGateResult
}

class FirebaseAppCheckAuthGate(
    private val timeoutMs: Long = DEFAULT_APP_CHECK_TIMEOUT_MS,
    private val tokenFetcher: suspend (Boolean) -> String = ::fetchFirebaseAppCheckToken,
    private val onLogWarning: (String) -> Unit = { message -> Log.w(TAG, message) },
) : AppCheckAuthGate {

    override suspend fun verifyAttestation(forceRefresh: Boolean): AppCheckGateResult {
        return try {
            val token = withTimeout(timeoutMs) {
                tokenFetcher(forceRefresh)
            }
            if (token.isNotBlank()) {
                AppCheckGateResult.Verified
            } else {
                onLogWarning("App Check returned an empty token.")
                AppCheckGateResult.Rejected("empty_token")
            }
        } catch (_: TimeoutCancellationException) {
            onLogWarning("App Check attestation timed out after ${timeoutMs}ms.")
            AppCheckGateResult.Rejected("timeout")
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            val reason = classifyAppCheckGateFailure(e)
            onLogWarning("App Check attestation rejected ($reason).")
            AppCheckGateResult.Rejected(reason)
        }
    }
}

private suspend fun fetchFirebaseAppCheckToken(forceRefresh: Boolean): String {
    val result = FirebaseAppCheck.getInstance()
        .getAppCheckToken(forceRefresh)
        .awaitTaskResult()
    return result.token
}

internal fun classifyAppCheckGateFailure(throwable: Throwable): String {
    for (current in throwable.causeChain()) {
        if (current is TimeoutCancellationException) return "timeout"
        if (current is FirebaseTooManyRequestsException) return "rate_limited"
        if (current is FirebaseNetworkException) return "network"
        if (current is FirebaseApiNotAvailableException) return "play_services_unavailable"

        val className = current::class.java.name
        val message = current.message.orEmpty().lowercase()

        if (current is IllegalStateException && (
                message.contains("not initialized") ||
                    message.contains("firebaseapp") ||
                    message.contains("provider")
                )
        ) {
            return "not_initialized"
        }
        if (className.contains("UnknownHost") ||
            className.contains("SocketTimeout") ||
            className.contains("ConnectException")
        ) {
            return "network"
        }
        if (message.contains("429") ||
            message.contains("too many requests") ||
            message.contains("too many attempts") ||
            message.contains("too_many_requests")
        ) {
            return "rate_limited"
        }
        if (message.contains("app attestation failed") ||
            message.contains("attestation") ||
            message.contains("403") ||
            message.contains("unlicensed") ||
            message.contains("unrecognized") ||
            message.contains("integrity") ||
            message.contains("app_not_authorized") ||
            message.contains("permission_denied")
        ) {
            return "attestation_failed"
        }
        if (message.contains("play services") ||
            message.contains("google play") ||
            message.contains("api_not_available") ||
            message.contains("service_missing") ||
            message.contains("service_disabled")
        ) {
            return "play_services_unavailable"
        }
        if (message.contains("400") ||
            message.contains("invalid") ||
            message.contains("app check")
        ) {
            return "invalid_request"
        }
    }
    return "rejected"
}

/**
 * Returns a sanitized diagnostic reason code if [throwable] represents an App Check,
 * attestation, or app-authorization rejection from Firebase Auth; otherwise returns null
 * so standard outcomes (such as offline, cancellation, or account collision) remain intact.
 */
internal fun classifyFirebaseAuthUnavailableReason(throwable: Throwable): String? {
    for (current in throwable.causeChain()) {
        if (current is FirebaseAuthUserCollisionException) return null
        if (current is FirebaseApiNotAvailableException) return "play_services_unavailable"
        val authCode = (current as? FirebaseAuthException)?.errorCode
        val matched = classifyFirebaseAuthUnavailableReason(
            errorCode = authCode,
            message = current.message,
            exceptionClassName = current::class.java.name,
        )
        if (matched != null) return matched
    }
    return null
}

internal fun classifyFirebaseAuthUnavailableReason(
    errorCode: String?,
    message: String?,
    exceptionClassName: String?,
): String? {
    val normalizedCode = errorCode?.trim()?.uppercase().orEmpty()
    if (normalizedCode == "ERROR_WEB_CONTEXT_CANCELED" || normalizedCode == "ERROR_USER_CANCELLED") {
        return null
    }
    UNAVAILABLE_AUTH_ERROR_CODES[normalizedCode]?.let { return it }

    val normalizedClass = exceptionClassName.orEmpty()
    if (normalizedClass.contains("FirebaseApiNotAvailableException")) {
        return "play_services_unavailable"
    }
    if (normalizedClass.contains("AppCheck", ignoreCase = true)) {
        return "auth_app_check_rejected"
    }

    val normalizedMessage = message.orEmpty().lowercase()
    if (normalizedMessage.isBlank()) return null

    if (APP_CHECK_MESSAGE_MARKERS.any { normalizedMessage.contains(it) }) {
        return "auth_app_check_rejected"
    }
    if (APP_NOT_AUTHORIZED_MARKERS.any { normalizedMessage.contains(it) }) {
        return "app_not_authorized"
    }
    return null
}

private fun Throwable.causeChain(maxDepth: Int = 5): List<Throwable> {
    val chain = ArrayList<Throwable>(maxDepth)
    var current: Throwable? = this
    while (current != null && chain.size < maxDepth && current !in chain) {
        chain.add(current)
        current = current.cause
    }
    return chain
}

internal suspend fun <T> Task<T>.awaitTaskResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { exception ->
        if (cont.isActive) cont.resumeWithException(exception)
    }
    addOnCanceledListener {
        if (cont.isActive) cont.cancel()
    }
}
