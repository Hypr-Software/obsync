package com.hypr.obsync.feedback

import androidx.annotation.RawRes
import com.hypr.obsync.R

enum class FeedbackCue(
    @RawRes val rawResId: Int,
    val preferMediaPlayer: Boolean = false,
    val defaultAllowHaptics: Boolean = true,
) {
    CLASP(R.raw.clasp),
    UNCLASP(R.raw.unclasp),
    ROCKER(R.raw.rocker),
    UNDO(R.raw.undo),
    NUDGE(R.raw.nudge),
    REVEAL(R.raw.reveal, preferMediaPlayer = true),
    CALLOUT(R.raw.callout, defaultAllowHaptics = false),
    DOWNLINK(R.raw.downlink),
    UPLINK(R.raw.uplink),
    SEAL(R.raw.seal),
    SHAKE(R.raw.shake),
}
