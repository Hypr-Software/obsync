package com.hypr.obsync.feedback

import org.junit.Assert.assertEquals
import org.junit.Test

class TapticSoundVolumeTest {

    @Test
    fun `all feedback cues are scaled down by 30 percent`() {
        assertEquals(0.70f, TapticSoundEngine.MASTER_VOLUME_SCALE, 0.0001f)
        assertEquals(0.85f * 0.70f, TapticSoundEngine.volumeForCue(FeedbackCue.ROCKER), 0.0001f)
        assertEquals(0.92f * 0.70f, TapticSoundEngine.volumeForCue(FeedbackCue.CALLOUT), 0.0001f)
        assertEquals(0.95f * 0.70f, TapticSoundEngine.volumeForCue(FeedbackCue.REVEAL), 0.0001f)

        FeedbackCue.entries
            .filterNot { it == FeedbackCue.ROCKER || it == FeedbackCue.CALLOUT || it == FeedbackCue.REVEAL }
            .forEach { cue ->
                assertEquals(
                    "Unexpected scaled volume for $cue",
                    0.90f * 0.70f,
                    TapticSoundEngine.volumeForCue(cue),
                    0.0001f,
                )
            }
    }
}
