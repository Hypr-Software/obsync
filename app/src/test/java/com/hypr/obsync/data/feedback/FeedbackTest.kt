package com.hypr.obsync.data.feedback

import com.hypr.obsync.ui.FeedbackDraftsState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedbackTest {

    @Test
    fun `validator rejects blank and too-short inputs`() {
        val blank = FeedbackValidator.validate("   ", "")
        assertEquals(FeedbackFieldError.TITLE_REQUIRED, blank.titleError)
        assertEquals(FeedbackFieldError.DESCRIPTION_REQUIRED, blank.descriptionError)
        assertFalse(blank.isValid)

        val short = FeedbackValidator.validate("Bug", "too short")
        assertEquals(FeedbackFieldError.TITLE_TOO_SHORT, short.titleError)
        assertEquals(FeedbackFieldError.DESCRIPTION_TOO_SHORT, short.descriptionError)
        assertFalse(short.isValid)
    }

    @Test
    fun `validator accepts trimmed valid title and description`() {
        val valid = FeedbackValidator.validate(
            title = "  Sync stops after sleep  ",
            description = "  When my phone wakes up, pulling waits until I reopen the app.  ",
        )
        assertTrue(valid.isValid)
    }

    @Test
    fun `sanitizeRequest scrubs tokens emails and storage paths`() {
        val request = FeedbackValidator.sanitizeRequest(
            title = "Crash with ghp_1234567890abcdef",
            description = "Email me at alice@example.com about /storage/emulated/0/Documents/MyVault",
            diagnostics = FeedbackDiagnostics(
                appVersion = "1.0.0",
                versionCode = 10000,
                androidVersion = "15",
                apiLevel = 35,
                deviceManufacturer = "Google",
                deviceModel = "Pixel 9",
            ),
        )
        assertFalse(request.title.contains("ghp_1234567890abcdef"))
        assertFalse(request.description.contains("alice@example.com"))
        assertFalse(request.description.contains("/storage/emulated/0/Documents/MyVault"))
        assertEquals("1.0.0", request.diagnostics?.appVersion)
    }

    @Test
    fun `drafts stay independent and reset only for submitted type`() {
        val updated = FeedbackDraftsState()
            .update(FeedbackType.FEATURE) { it.copy(title = "Darker pill", description = "Would love an ultra-dim option.") }
            .update(FeedbackType.BUG) { it.copy(title = "Crash on pull", description = "Steps to reproduce the crash.") }

        assertFalse(updated.feature.includeDiagnostics)
        assertTrue(updated.bug.includeDiagnostics)

        val afterFeatureReset = updated.reset(FeedbackType.FEATURE)
        assertEquals("", afterFeatureReset.feature.title)
        assertEquals("Crash on pull", afterFeatureReset.bug.title)
    }
}
