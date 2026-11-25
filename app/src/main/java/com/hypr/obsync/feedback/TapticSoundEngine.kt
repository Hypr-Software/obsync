package com.hypr.obsync.feedback

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.staticCompositionLocalOf
import com.hypr.obsync.data.prefs.ObsyncPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

interface TapticSoundEngine {
    fun updateSettingsImmediate(
        soundEnabled: Boolean? = null,
        hapticsEnabled: Boolean? = null,
    )

    fun play(
        cue: FeedbackCue,
        allowHaptics: Boolean = cue.defaultAllowHaptics,
    )

    fun playToggle(checked: Boolean)

    fun release()

    companion object {
        internal const val MASTER_VOLUME_SCALE = 0.70f

        internal fun volumeForCue(cue: FeedbackCue): Float {
            val baseVolume = when (cue) {
                FeedbackCue.ROCKER -> 0.85f
                FeedbackCue.CALLOUT -> 0.92f
                FeedbackCue.REVEAL -> 0.95f
                else -> 0.90f
            }
            return (baseVolume * MASTER_VOLUME_SCALE).coerceIn(0f, 1f)
        }
    }
}

class DefaultTapticSoundEngine(
    private val context: Context,
    private val preferences: ObsyncPreferences,
) : TapticSoundEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var soundEffectsEnabled: Boolean = true

    @Volatile
    private var hapticsEnabled: Boolean = true

    private val audioManager: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val notificationManager: NotificationManager? =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private val sonificationAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val notificationEventAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(6)
        .setAudioAttributes(sonificationAttributes)
        .build()

    private val cueToSoundId = ConcurrentHashMap<FeedbackCue, Int>()
    private val loadedSoundIds = ConcurrentHashMap.newKeySet<Int>()
    private val activePlayers = ConcurrentHashMap.newKeySet<MediaPlayer>()
    private var revealPlayer: MediaPlayer? = null

    init {
        soundPool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) {
                loadedSoundIds.add(sampleId)
            }
        }
        FeedbackCue.entries.filter { !it.preferMediaPlayer }.forEach { cue ->
            runCatching {
                val id = soundPool.load(context, cue.rawResId, 1)
                if (id != 0) {
                    cueToSoundId[cue] = id
                }
            }
        }
        scope.launch {
            preferences.settingsFlow.collectLatest { settings ->
                soundEffectsEnabled = settings.soundEffectsEnabled
                hapticsEnabled = settings.hapticsEnabled
            }
        }
    }

    override fun updateSettingsImmediate(
        soundEnabled: Boolean?,
        hapticsEnabled: Boolean?,
    ) {
        soundEnabled?.let { this.soundEffectsEnabled = it }
        hapticsEnabled?.let { this.hapticsEnabled = it }
    }

    override fun play(
        cue: FeedbackCue,
        allowHaptics: Boolean,
    ) {
        if (cue == FeedbackCue.UNCLASP) {
            stopRevealPlayback()
        }

        val shouldPlayAudio = soundEffectsEnabled && isAudioAllowedByDevice()
        val shouldPlayHaptics = allowHaptics && hapticsEnabled && (vibrator?.hasVibrator() == true)

        if (cue.preferMediaPlayer) {
            if (shouldPlayAudio) {
                val started = playWithMediaPlayer(cue, isReveal = cue == FeedbackCue.REVEAL)
                if (shouldPlayHaptics && started) {
                    playHaptic(cue)
                } else if (shouldPlayHaptics && !started) {
                    playHaptic(cue)
                }
            } else if (shouldPlayHaptics) {
                playHaptic(cue)
            }
            return
        }

        if (shouldPlayAudio) {
            playAudio(cue)
        }
        if (shouldPlayHaptics) {
            playHaptic(cue)
        }
    }

    override fun playToggle(checked: Boolean) {
        play(if (checked) FeedbackCue.CLASP else FeedbackCue.UNCLASP)
    }

    private fun isAudioAllowedByDevice(): Boolean {
        val ringer = audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
        if (ringer != AudioManager.RINGER_MODE_NORMAL) {
            return false
        }
        val dndFilter = notificationManager?.currentInterruptionFilter
            ?: NotificationManager.INTERRUPTION_FILTER_ALL
        return dndFilter == NotificationManager.INTERRUPTION_FILTER_ALL ||
            dndFilter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    private fun playAudio(cue: FeedbackCue) {
        val soundId = cueToSoundId[cue]
        if (soundId != null && soundId in loadedSoundIds) {
            val volume = TapticSoundEngine.volumeForCue(cue)
            val streamId = soundPool.play(soundId, volume, volume, 1, 0, 1.0f)
            if (streamId != 0) {
                return
            }
        }
        playWithMediaPlayer(cue, isReveal = false)
    }

    private fun playWithMediaPlayer(
        cue: FeedbackCue,
        isReveal: Boolean,
    ): Boolean {
        return runCatching {
            if (isReveal) {
                stopRevealPlayback()
            }
            val afd = context.resources.openRawResourceFd(cue.rawResId) ?: return false
            val player = MediaPlayer()
            player.setAudioAttributes(
                if (cue == FeedbackCue.CALLOUT) notificationEventAttributes else sonificationAttributes,
            )
            player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            val vol = TapticSoundEngine.volumeForCue(cue)
            player.setVolume(vol, vol)
            player.setOnCompletionListener { mp ->
                activePlayers.remove(mp)
                if (revealPlayer === mp) {
                    revealPlayer = null
                }
                runCatching { mp.release() }
            }
            player.setOnErrorListener { mp, _, _ ->
                activePlayers.remove(mp)
                if (revealPlayer === mp) {
                    revealPlayer = null
                }
                runCatching { mp.release() }
                true
            }
            player.prepare()
            if (isReveal) {
                revealPlayer = player
            }
            activePlayers.add(player)
            player.start()
            true
        }.getOrDefault(false)
    }

    private fun stopRevealPlayback() {
        val current = revealPlayer ?: return
        revealPlayer = null
        activePlayers.remove(current)
        runCatching {
            if (current.isPlaying) {
                current.stop()
            }
            current.release()
        }
    }

    private fun playHaptic(cue: FeedbackCue) {
        val vib = vibrator ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val composition = buildCompositionOrNull(vib, cue)
                if (composition != null) {
                    vibrateEffect(vib, composition)
                    return
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = buildWaveformEffect(cue, vib.hasAmplitudeControl())
                vibrateEffect(vib, effect)
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(legacyPatternFor(cue), -1)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun vibrateEffect(vib: Vibrator, effect: VibrationEffect) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attrs = VibrationAttributes.Builder()
                .setUsage(VibrationAttributes.USAGE_TOUCH)
                .build()
            vib.vibrate(effect, attrs)
        } else {
            @Suppress("DEPRECATION")
            vib.vibrate(effect, sonificationAttributes)
        }
    }

    private fun buildCompositionOrNull(
        vib: Vibrator,
        cue: FeedbackCue,
    ): VibrationEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null

        val hasClick = vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)
        val hasTick = vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)
        if (!hasClick && !hasTick) return null

        val click = if (hasClick) VibrationEffect.Composition.PRIMITIVE_CLICK else VibrationEffect.Composition.PRIMITIVE_TICK
        val tick = if (hasTick) VibrationEffect.Composition.PRIMITIVE_TICK else VibrationEffect.Composition.PRIMITIVE_CLICK
        val lowTick = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK)
        ) {
            VibrationEffect.Composition.PRIMITIVE_LOW_TICK
        } else {
            tick
        }
        val thud = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_THUD)
        ) {
            VibrationEffect.Composition.PRIMITIVE_THUD
        } else {
            click
        }

        val comp = VibrationEffect.startComposition()
        when (cue) {
            FeedbackCue.CLASP -> {
                // Crisp snap at 0ms + tight micro-latch at 26ms
                comp.addPrimitive(click, 1.0f, 0)
                comp.addPrimitive(tick, 0.78f, 26)
            }

            FeedbackCue.UNCLASP -> {
                // Soft release tick at 0ms + main peak at 24ms
                comp.addPrimitive(tick, 0.65f, 0)
                comp.addPrimitive(lowTick, 0.88f, 24)
            }

            FeedbackCue.ROCKER -> {
                // Single decisive mechanical switch click
                comp.addPrimitive(click, 0.96f, 0)
            }

            FeedbackCue.UNDO -> {
                // Reverse sweep synced to 25ms / 50ms / 75ms peaks
                comp.addPrimitive(tick, 0.72f, 20)
                comp.addPrimitive(click, 0.94f, 25)
                comp.addPrimitive(lowTick, 0.62f, 26)
            }

            FeedbackCue.NUDGE -> {
                // Twin sharp alert taps at 0ms and 100ms
                comp.addPrimitive(click, 1.0f, 0)
                comp.addPrimitive(click, 0.96f, 95)
            }

            FeedbackCue.REVEAL -> {
                // Immediate finger latch + ascending pulses synced to 680ms / 870ms / 1070ms / 1300ms / 1560ms
                comp.addPrimitive(tick, 0.78f, 0)
                comp.addPrimitive(lowTick, 0.54f, 680)
                comp.addPrimitive(tick, 0.72f, 190)
                comp.addPrimitive(click, 0.96f, 200)
                comp.addPrimitive(thud, 1.0f, 230)
                comp.addPrimitive(tick, 0.62f, 260)
            }

            FeedbackCue.DOWNLINK -> {
                // Subtle pull start + crisp arrival impact at ~150ms / 180ms
                comp.addPrimitive(tick, 0.48f, 0)
                comp.addPrimitive(click, 0.96f, 148)
                comp.addPrimitive(thud, 0.84f, 30)
            }

            FeedbackCue.UPLINK -> {
                // Ascending push cadence: 25ms -> 75ms -> 145ms
                comp.addPrimitive(tick, 0.52f, 25)
                comp.addPrimitive(tick, 0.76f, 48)
                comp.addPrimitive(click, 1.0f, 68)
            }

            FeedbackCue.SEAL -> {
                // Firm lock-in thud + confirmation click
                comp.addPrimitive(thud, 1.0f, 0)
                comp.addPrimitive(click, 0.90f, 45)
            }

            FeedbackCue.SHAKE -> {
                // Rapid triple conflict rattle at 0ms / 50ms / 100ms
                comp.addPrimitive(click, 1.0f, 0)
                comp.addPrimitive(tick, 0.90f, 46)
                comp.addPrimitive(tick, 0.75f, 48)
            }

            FeedbackCue.CALLOUT -> return null
        }
        return comp.compose()
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildWaveformEffect(
        cue: FeedbackCue,
        hasAmplitudeControl: Boolean,
    ): VibrationEffect {
        val (timings, amplitudes) = when (cue) {
            FeedbackCue.CLASP -> longArrayOf(0, 18, 14, 12) to intArrayOf(0, 255, 0, 195)

            FeedbackCue.UNCLASP -> longArrayOf(0, 10, 16, 16) to intArrayOf(0, 165, 0, 230)

            FeedbackCue.ROCKER -> longArrayOf(0, 16) to intArrayOf(0, 245)

            FeedbackCue.UNDO -> longArrayOf(20, 12, 16, 18, 14, 10) to intArrayOf(0, 185, 0, 240, 0, 160)

            FeedbackCue.NUDGE -> longArrayOf(0, 22, 76, 22) to intArrayOf(0, 255, 0, 245)

            FeedbackCue.REVEAL -> longArrayOf(
                0, 14,
                666, 14,
                176, 16,
                184, 24,
                206, 32,
                228, 14,
            ) to intArrayOf(
                0, 195,
                0, 135,
                0, 185,
                0, 245,
                0, 255,
                0, 165,
            )

            FeedbackCue.DOWNLINK -> longArrayOf(0, 10, 140, 22, 18, 16) to intArrayOf(0, 125, 0, 245, 0, 205)

            FeedbackCue.UPLINK -> longArrayOf(25, 10, 40, 14, 52, 22) to intArrayOf(0, 135, 0, 195, 0, 255)

            FeedbackCue.SEAL -> longArrayOf(0, 28, 22, 16) to intArrayOf(0, 255, 0, 230)

            FeedbackCue.SHAKE -> longArrayOf(0, 20, 30, 16, 32, 12) to intArrayOf(0, 255, 0, 225, 0, 185)

            FeedbackCue.CALLOUT -> longArrayOf(0) to intArrayOf(0)
        }
        return if (hasAmplitudeControl) {
            VibrationEffect.createWaveform(timings, amplitudes, -1)
        } else {
            VibrationEffect.createWaveform(timings, -1)
        }
    }

    private fun legacyPatternFor(cue: FeedbackCue): LongArray = when (cue) {
        FeedbackCue.CLASP -> longArrayOf(0, 18, 14, 12)
        FeedbackCue.UNCLASP -> longArrayOf(0, 10, 16, 16)
        FeedbackCue.ROCKER -> longArrayOf(0, 16)
        FeedbackCue.UNDO -> longArrayOf(20, 12, 16, 18, 14, 10)
        FeedbackCue.NUDGE -> longArrayOf(0, 22, 76, 22)
        FeedbackCue.REVEAL -> longArrayOf(0, 14, 666, 14, 176, 16, 184, 24, 206, 32, 228, 14)
        FeedbackCue.DOWNLINK -> longArrayOf(0, 10, 140, 22, 18, 16)
        FeedbackCue.UPLINK -> longArrayOf(25, 10, 40, 14, 52, 22)
        FeedbackCue.SEAL -> longArrayOf(0, 28, 22, 16)
        FeedbackCue.SHAKE -> longArrayOf(0, 20, 30, 16, 32, 12)
        FeedbackCue.CALLOUT -> longArrayOf(0)
    }

    override fun release() {
        runCatching { soundPool.release() }
        activePlayers.toList().forEach { mp ->
            runCatching { mp.release() }
        }
        activePlayers.clear()
        revealPlayer = null
    }
}

val LocalTapticSoundEngine = staticCompositionLocalOf<TapticSoundEngine?> { null }
