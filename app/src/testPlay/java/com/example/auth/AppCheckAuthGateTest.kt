package com.example.auth

import com.example.ui.FirebaseGitHubAuthUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

class AppCheckAuthGateTest {

    @Test
    fun `returns Verified when token is non-blank and passes forceRefresh`() = runTest {
        var receivedForceRefresh: Boolean? = null
        val logs = mutableListOf<String>()
        val gate = FirebaseAppCheckAuthGate(
            tokenFetcher = { forceRefresh ->
                receivedForceRefresh = forceRefresh
                "eyJhbGciOiJSUzI1NiJ9.secret_payload.sig"
            },
            onLogWarning = { logs += it },
        )

        val result = gate.verifyAttestation(forceRefresh = false)

        assertEquals(AppCheckGateResult.Verified, result)
        assertEquals(false, receivedForceRefresh)
        assertTrue(logs.isEmpty())
    }

    @Test
    fun `rejects empty and whitespace tokens without logging token content`() = runTest {
        val logs = mutableListOf<String>()
        val blankGate = FirebaseAppCheckAuthGate(
            tokenFetcher = { "   \n  " },
            onLogWarning = { logs += it },
        )

        val result = blankGate.verifyAttestation(forceRefresh = false)

        assertEquals(AppCheckGateResult.Rejected("empty_token"), result)
        assertEquals(1, logs.size)
        assertFalse(logs.first().contains("\n"))
    }

    @Test
    fun `rejects with timeout when token fetch exceeds configured limit`() = runTest {
        val logs = mutableListOf<String>()
        val gate = FirebaseAppCheckAuthGate(
            timeoutMs = 500L,
            tokenFetcher = {
                delay(5_000L)
                "never-returned"
            },
            onLogWarning = { logs += it },
        )

        val result = gate.verifyAttestation(forceRefresh = false)

        assertEquals(AppCheckGateResult.Rejected("timeout"), result)
        assertEquals(1, logs.size)
    }

    @Test
    fun `rethrows external CancellationException`() = runTest {
        val gate = FirebaseAppCheckAuthGate(
            tokenFetcher = { throw CancellationException("caller cancelled") },
            onLogWarning = {},
        )

        try {
            gate.verifyAttestation(forceRefresh = false)
            fail("Expected CancellationException to be rethrown")
        } catch (expected: CancellationException) {
            assertEquals("caller cancelled", expected.message)
        }
    }

    @Test
    fun `classifies 403 attestation failure and omits raw exception details from logs`() = runTest {
        val logs = mutableListOf<String>()
        val sensitiveDetail = "Error returned from API. code: 403 body: App attestation failed debug=998877"
        val gate = FirebaseAppCheckAuthGate(
            tokenFetcher = { throw RuntimeException(sensitiveDetail) },
            onLogWarning = { logs += it },
        )

        val result = gate.verifyAttestation(forceRefresh = false)

        assertEquals(AppCheckGateResult.Rejected("attestation_failed"), result)
        assertEquals(1, logs.size)
        assertFalse(logs.first().contains("998877"))
        assertFalse(logs.first().contains("App attestation failed"))
    }

    @Test
    fun `classifies common App Check gate failures into sanitized reason codes`() {
        assertEquals(
            "not_initialized",
            classifyAppCheckGateFailure(IllegalStateException("Default FirebaseApp is not initialized")),
        )
        assertEquals(
            "rate_limited",
            classifyAppCheckGateFailure(RuntimeException("HTTP 429: TOO_MANY_REQUESTS")),
        )
        assertEquals(
            "attestation_failed",
            classifyAppCheckGateFailure(RuntimeException("Play Integrity verdict UNLICENSED")),
        )
        assertEquals(
            "play_services_unavailable",
            classifyAppCheckGateFailure(RuntimeException("Google Play services missing on device")),
        )
        assertEquals(
            "rejected",
            classifyAppCheckGateFailure(RuntimeException("unexpected failure")),
        )
    }

    @Test
    fun `classifies Firebase Auth unavailable codes and messages`() {
        assertEquals(
            "app_not_authorized",
            classifyFirebaseAuthUnavailableReason("ERROR_APP_NOT_AUTHORIZED", "Not authorized", null),
        )
        assertEquals(
            "operation_not_allowed",
            classifyFirebaseAuthUnavailableReason("ERROR_OPERATION_NOT_ALLOWED", "Disabled", null),
        )
        assertEquals(
            "invalid_app_credential",
            classifyFirebaseAuthUnavailableReason("ERROR_INVALID_APP_CREDENTIAL", "Bad credential", null),
        )
        assertEquals(
            "auth_app_check_rejected",
            classifyFirebaseAuthUnavailableReason("ERROR_APP_CHECK_TOKEN_INVALID", "Invalid token", null),
        )
        assertEquals(
            "auth_app_check_rejected",
            classifyFirebaseAuthUnavailableReason(
                "ERROR_INTERNAL_ERROR",
                "An internal error has occurred. [ Error code:39 ]",
                null,
            ),
        )
        assertEquals(
            "auth_app_check_rejected",
            classifyFirebaseAuthUnavailableReason(
                null,
                "App attestation failed (code: 403)",
                "com.google.firebase.FirebaseException",
            ),
        )
        assertEquals(
            "auth_app_check_rejected",
            classifyFirebaseAuthUnavailableReason(
                null,
                "blocked",
                "com.google.firebase.appcheck.FirebaseAppCheckException",
            ),
        )
        assertEquals(
            "play_services_unavailable",
            classifyFirebaseAuthUnavailableReason(
                null,
                "missing",
                "com.google.firebase.FirebaseApiNotAvailableException",
            ),
        )
    }

    @Test
    fun `ignores cancellations and ordinary non-attestation errors`() {
        assertNull(
            classifyFirebaseAuthUnavailableReason("ERROR_WEB_CONTEXT_CANCELED", "User cancelled", null),
        )
        assertNull(
            classifyFirebaseAuthUnavailableReason("ERROR_USER_CANCELLED", "Cancelled", null),
        )
        assertNull(
            classifyFirebaseAuthUnavailableReason("ERROR_USER_MISMATCH", "Different account", null),
        )
        assertNull(
            classifyFirebaseAuthUnavailableReason(null, "A network error occurred", "java.io.IOException"),
        )
    }

    @Test
    fun `walks wrapped cause chain safely including cycles`() {
        val root = RuntimeException("Missing Firebase App Check token")
        val wrapped = IllegalStateException("outer", root)
        assertEquals("auth_app_check_rejected", classifyFirebaseAuthUnavailableReason(wrapped))

        val a = RuntimeException("cycle a")
        val b = RuntimeException("cycle b", a)
        a.initCause(b)
        assertNull(classifyFirebaseAuthUnavailableReason(a))
    }

    @Test
    fun `preserves account collisions and classifies authorization and network markers`() {
        assertNull(
            classifyFirebaseAuthUnavailableReason(
                "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL",
                "An account already exists with the same email address.",
                "com.google.firebase.auth.FirebaseAuthUserCollisionException",
            ),
        )
        assertEquals(
            "app_not_authorized",
            classifyFirebaseAuthUnavailableReason(
                null,
                "This app is not authorized to use Firebase Authentication.",
                "com.google.firebase.auth.FirebaseAuthException",
            ),
        )
        assertEquals(
            "auth_app_check_rejected",
            classifyFirebaseAuthUnavailableReason("ERROR_APP_CHECK_FAILED", "Rejected", null),
        )
        assertEquals(
            "not_initialized",
            classifyAppCheckGateFailure(IllegalStateException("No AppCheckProvider installed")),
        )
        assertEquals(
            "network",
            classifyAppCheckGateFailure(java.net.UnknownHostException("offline")),
        )
    }

    @Test
    fun `unavailable string resource is neutral and omits licensing internals`() {
        val stringsFile = listOf(
            File("src/main/res/values/strings.xml"),
            File("app/src/main/res/values/strings.xml"),
        ).firstOrNull { it.isFile }
        assertNotNull("Expected strings.xml to exist", stringsFile)

        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            isXIncludeAware = false
            isExpandEntityReferences = false
        }
        val doc = factory.newDocumentBuilder().parse(stringsFile!!)
        val nodes = doc.getElementsByTagName("string")
        var message: String? = null
        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as? Element ?: continue
            if (element.getAttribute("name") == "error_github_auth_unavailable") {
                message = element.textContent
                break
            }
        }

        assertEquals("GitHub auth cannot be used at the moment.", message)
        val lower = message!!.lowercase()
        listOf("license", "play store", "app check", "firebase", "integrity", "purchase", "paid").forEach { term ->
            assertFalse("Unexpected term '$term' in unavailable copy", lower.contains(term))
        }
    }

    @Test
    fun `auth UI state defaults and unavailable outcome remain quiet and non-busy`() {
        val initial = FirebaseGitHubAuthUiState()
        assertFalse(initial.isUnavailable)
        assertFalse(initial.isBusy)
        assertFalse(initial.hasCollision)

        val outcome = GitHubAuthOutcome.Unavailable(
            message = "GitHub auth cannot be used at the moment.",
            reasonCode = "attestation_failed",
        )
        val unavailableState = FirebaseGitHubAuthUiState(
            errorMessage = outcome.message,
            isUnavailable = true,
        )
        assertTrue(unavailableState.isUnavailable)
        assertFalse(unavailableState.isBusy)
        assertFalse(unavailableState.hasCollision)
        assertEquals("attestation_failed", outcome.reasonCode)
    }
}
