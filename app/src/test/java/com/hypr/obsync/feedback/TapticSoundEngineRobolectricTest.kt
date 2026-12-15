package com.hypr.obsync.feedback

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.hypr.obsync.data.prefs.DataStoreObsyncPreferences
import com.hypr.obsync.data.prefs.ObsyncPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TapticSoundEngineRobolectricTest {

    private lateinit var context: Context
    private lateinit var preferences: ObsyncPreferences
    private lateinit var engine: TapticSoundEngine

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        preferences = DataStoreObsyncPreferences(context)
        engine = DefaultTapticSoundEngine(context, preferences)
    }

    @Test
    fun `all 11 feedback cues resolve to valid raw audio resources`() {
        assertEquals(11, FeedbackCue.entries.size)
        FeedbackCue.entries.forEach { cue ->
            val afd = context.resources.openRawResourceFd(cue.rawResId)
            assertNotNull("Missing raw audio resource for $cue", afd)
            afd.use {
                assertTrue("Empty audio asset for $cue", it.length > 0L)
            }
        }
    }

    @Test
    fun `callout disables haptics by default and reveal uses MediaPlayer`() {
        assertFalse(FeedbackCue.CALLOUT.defaultAllowHaptics)
        assertTrue(FeedbackCue.REVEAL.preferMediaPlayer)
        assertTrue(FeedbackCue.CLASP.defaultAllowHaptics)
        assertTrue(FeedbackCue.UNCLASP.defaultAllowHaptics)
        assertTrue(FeedbackCue.ROCKER.defaultAllowHaptics)
        assertTrue(FeedbackCue.UNDO.defaultAllowHaptics)
        assertTrue(FeedbackCue.NUDGE.defaultAllowHaptics)
        assertTrue(FeedbackCue.DOWNLINK.defaultAllowHaptics)
        assertTrue(FeedbackCue.UPLINK.defaultAllowHaptics)
        assertTrue(FeedbackCue.SEAL.defaultAllowHaptics)
        assertTrue(FeedbackCue.SHAKE.defaultAllowHaptics)
    }

    @Test
    fun `preferences persist sound effects and haptics toggles`() = runBlocking {
        val initial = preferences.settingsFlow.first()
        assertTrue(initial.soundEffectsEnabled)
        assertTrue(initial.hapticsEnabled)

        preferences.setSoundEffectsEnabled(false)
        preferences.setHapticsEnabled(false)

        val updated = preferences.settingsFlow.first()
        assertFalse(updated.soundEffectsEnabled)
        assertFalse(updated.hapticsEnabled)
    }

    @Test
    fun `engine plays cues without throwing across ringer modes and toggles`() {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.ringerMode = AudioManager.RINGER_MODE_SILENT
        FeedbackCue.entries.forEach { cue ->
            engine.play(cue)
        }

        audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
        FeedbackCue.entries.forEach { cue ->
            engine.play(cue)
        }

        engine.playToggle(true)
        engine.playToggle(false)
        engine.release()
    }
}
