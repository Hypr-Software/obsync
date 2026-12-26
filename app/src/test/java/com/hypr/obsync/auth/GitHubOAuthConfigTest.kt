package com.hypr.obsync.auth

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.hypr.obsync.config.DistributionConfig
import com.hypr.obsync.testing.FakeGitHubRepository
import com.hypr.obsync.testing.FakeObsyncPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GitHubOAuthConfigTest {

    @Test
    fun rejectsPlaceholderAndMalformedClientIds() {
        assertFalse(isValidGitHubClientId(""))
        assertFalse(isValidGitHubClientId("   "))
        assertFalse(isValidGitHubClientId("\"\""))
        assertFalse(isValidGitHubClientId("YOUR_GITHUB_OAUTH_CLIENT_ID"))
        assertFalse(isValidGitHubClientId("\"YOUR_GITHUB_OAUTH_CLIENT_ID\""))
        assertFalse(isValidGitHubClientId("GITHUB_OAUTH_CLIENT_ID_DEFAULT_VALUE"))
        assertFalse(isValidGitHubClientId("REPLACE_WITH_CLIENT_ID"))
        assertFalse(isValidGitHubClientId("placeholder_id"))
        assertFalse(isValidGitHubClientId("CHANGEME"))
        assertFalse(isValidGitHubClientId("1234567"))
        assertFalse(isValidGitHubClientId("Ov23li bad id"))
        assertFalse(isValidGitHubClientId("short"))
    }

    @Test
    fun acceptsValidClientIdsAndStripsQuotes() {
        assertTrue(isValidGitHubClientId("Ov23liAbCdEf12345678"))
        assertTrue(isValidGitHubClientId("Iv1.a1b2c3d4e5f6g7h8"))
        assertTrue(isValidGitHubClientId("  \"Ov23liAbCdEf12345678\"  "))
        assertTrue(isValidGitHubClientId("0123456789abcdef1234"))
        assertEquals("Ov23liAbCdEf12345678", normalizeOAuthConfigValue("  \"Ov23liAbCdEf12345678\"  "))
    }

    @Test
    fun validatesAndNormalizesTokenBaseUrl() {
        assertFalse(isValidOAuthBaseUrl(""))
        assertFalse(isValidOAuthBaseUrl("\"\""))
        assertFalse(isValidOAuthBaseUrl("OAUTH_FUNCTION_BASE_URL_DEFAULT_VALUE"))
        assertFalse(isValidOAuthBaseUrl("YOUR_FUNCTION_URL"))
        assertFalse(isValidOAuthBaseUrl("ftp://example.com/oauth"))
        assertTrue(isValidOAuthBaseUrl("https://us-central1-example.cloudfunctions.net/oauth"))
        assertEquals(
            "https://us-central1-example.cloudfunctions.net/oauth/",
            normalizeOAuthBaseUrl(" \"https://us-central1-example.cloudfunctions.net/oauth\" "),
        )
    }

    @Test
    fun buildsAuthorizeUriWithoutOfflineAccessScope() {
        val uri = buildGitHubAuthorizeUri(
            clientId = " \"Ov23liAbCdEf12345678\" ",
            state = "state-123",
        )
        assertEquals("https", uri.scheme)
        assertEquals("github.com", uri.host)
        assertEquals("/login/oauth/authorize", uri.path)
        assertEquals("Ov23liAbCdEf12345678", uri.getQueryParameter("client_id"))
        assertEquals(OAUTH_REDIRECT_URI, uri.getQueryParameter("redirect_uri"))
        assertEquals("repo read:user user:email", uri.getQueryParameter("scope"))
        assertEquals("state-123", uri.getQueryParameter("state"))
    }

    @Test
    fun managerReportsUnconfiguredForPlaceholderClientId() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = FakeObsyncPreferences()
        val repo = FakeGitHubRepository()

        val placeholderManager = DefaultGitHubOAuthManager(
            appContext = app,
            preferences = prefs,
            gitHubRepository = repo,
            clientId = "YOUR_GITHUB_OAUTH_CLIENT_ID",
            tokenBaseUrl = "https://us-central1-example.cloudfunctions.net/oauth/",
        )
        assertFalse(placeholderManager.isConfigured)

        val validManager = DefaultGitHubOAuthManager(
            appContext = app,
            preferences = prefs,
            gitHubRepository = repo,
            clientId = " \"Ov23liAbCdEf12345678\" ",
            tokenBaseUrl = "https://us-central1-example.cloudfunctions.net/oauth",
        )
        assertEquals(!DistributionConfig.isGitHubDist, validManager.isConfigured)
    }
}
