package com.hypr.obsync.telemetry

import com.hypr.obsync.config.DistributionConfig
import com.hypr.obsync.data.local.TelemetryEventEntity
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test

class TelemetryPipelineTest {

    @Test
    fun privacyScrubberRedactsTokensEmailsAndVaultPaths() {
        val raw = "Failed pushing https://x-access-token:ghp_1234567890abcdef@github.com/user/repo.git " +
            "for alice@example.com at /storage/emulated/0/Documents/MyObsidianVault/SecretNote.md " +
            "with Authorization: Bearer secret_token_xyz and github_pat_ABCDEFGHIJKLMNOP"

        val scrubbed = PrivacyScrubber.scrub(raw, extraSecrets = listOf("custom_secret_value_123"))

        assertFalse(scrubbed.contains("ghp_1234567890abcdef"))
        assertFalse(scrubbed.contains("github_pat_ABCDEFGHIJKLMNOP"))
        assertFalse(scrubbed.contains("alice@example.com"))
        assertFalse(scrubbed.contains("MyObsidianVault"))
        assertFalse(scrubbed.contains("secret_token_xyz"))
        assertTrue(scrubbed.contains("<vault_path>"))
        assertTrue(scrubbed.contains("[REDACTED_EMAIL]"))
        assertTrue(scrubbed.contains("[REDACTED_GH_TOKEN]"))
    }

    @Test
    fun codeLocationResolverFindsAppOrigin() {
        val exception = IllegalStateException("Sync boom")
        val location = CodeLocationResolver.resolveFromThrowable(exception)
        assertTrue(location.startsWith("TelemetryPipelineTest.codeLocationResolverFindsAppOrigin:"))
    }

    @Test
    fun ingestClientBuildsValidBetterStackRequestAndMapsStatuses() {
        assumeFalse("Telemetry uploads are disabled in GitHub offline builds", DistributionConfig.isGitHubDist)

        var capturedUrl = ""
        var capturedAuth = ""
        var capturedBody = ""
        var mockCode = 202

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedUrl = req.url.toString()
                capturedAuth = req.header("Authorization").orEmpty()
                val buffer = okio.Buffer()
                req.body?.writeTo(buffer)
                capturedBody = buffer.readUtf8()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(mockCode)
                    .message("OK")
                    .body("".toResponseBody())
                    .build()
            }
            .build()

        val ingest = BetterStackIngestClient(
            hostProvider = { "https://in.logs.betterstack.com/" },
            tokenProvider = { "test_token_123" },
            okHttpClient = client,
        )

        val event = TelemetryEventEntity(
            id = 1L,
            createdAtMs = 1700000000000L,
            dtUtc = "2026-12-15T19:00:00.000Z",
            level = "error",
            eventType = "sync_failed",
            message = "Push rejected",
            codeLocation = "SyncOrchestrator.performSync:187",
            stackTrace = "",
            contextJson = """{"trigger":"MANUAL_PUSH","duration_ms":412}""",
        )

        mockCode = 202
        assertEquals(IngestResult.Success, ingest.sendBatch(listOf(event), "uuid-123"))
        assertEquals("https://in.logs.betterstack.com/", capturedUrl)
        assertEquals("Bearer test_token_123", capturedAuth)
        assertTrue(capturedBody.contains("\"dt\":\"2026-12-15T19:00:00.000Z\""))
        assertTrue(capturedBody.contains("\"event_type\":\"sync_failed\""))
        assertTrue(capturedBody.contains("\"install_id\":\"uuid-123\""))
        assertTrue(capturedBody.contains("\"code_location\":\"SyncOrchestrator.performSync:187\""))

        mockCode = 403
        assertTrue(ingest.sendBatch(listOf(event), "uuid-123") is IngestResult.AuthFailure)

        mockCode = 406
        assertTrue(ingest.sendBatch(listOf(event), "uuid-123") is IngestResult.DropBatchFailure)

        mockCode = 503
        assertTrue(ingest.sendBatch(listOf(event), "uuid-123") is IngestResult.RetryableFailure)
    }

    @Test
    fun ingestClientReturnsNotConfiguredForDefaultPlaceholders() {
        val ingest = BetterStackIngestClient(
            hostProvider = { "BETTER_STACK_HOST_DEFAULT_VALUE" },
            tokenProvider = { "BETTER_STACK_TOKEN_DEFAULT_VALUE" },
        )
        assertFalse(ingest.isConfigured())
        val event = TelemetryEventEntity(
            createdAtMs = 1L,
            dtUtc = "2026-12-15T19:00:00.000Z",
            level = "info",
            eventType = "app_session",
            message = "App session active",
        )
        assertEquals(IngestResult.NotConfigured, ingest.sendBatch(listOf(event), "uuid-123"))
    }
}
