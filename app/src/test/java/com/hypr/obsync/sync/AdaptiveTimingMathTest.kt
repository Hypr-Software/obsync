package com.hypr.obsync.sync

import com.hypr.obsync.data.prefs.TimingPreset
import com.hypr.obsync.sync.timing.AdaptiveTimingMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class AdaptiveTimingMathTest {

    @Test
    fun `beta prior prevents a single bounce sample from overreacting`() {
        val singleBounceEwma = AdaptiveTimingMath.updateBounceEwma(
            prevEwma = AdaptiveTimingMath.BETA_PRIOR_MEAN,
            returnedWithin60s = true,
        )
        val smoothedOne = AdaptiveTimingMath.smoothedBounceRate(singleBounceEwma, sampleCount = 1)
        val smoothedMany = AdaptiveTimingMath.smoothedBounceRate(0.95, sampleCount = 25)

        assertTrue(smoothedOne < 0.40)
        assertTrue(smoothedMany > 0.80)
        assertTrue(smoothedMany > smoothedOne)
    }

    @Test
    fun `preset grace windows stay strictly inside expected bounds`() {
        assertEquals(12_000L, AdaptiveTimingMath.computeAppSwitchGraceMs(0.0, TimingPreset.ECO))
        assertEquals(45_000L, AdaptiveTimingMath.computeAppSwitchGraceMs(1.0, TimingPreset.ECO))

        assertEquals(8_000L, AdaptiveTimingMath.computeAppSwitchGraceMs(0.0, TimingPreset.BALANCED))
        assertEquals(35_000L, AdaptiveTimingMath.computeAppSwitchGraceMs(1.0, TimingPreset.BALANCED))

        assertEquals(2_000L, AdaptiveTimingMath.computeAppSwitchGraceMs(0.0, TimingPreset.INSTANT))
        assertEquals(12_000L, AdaptiveTimingMath.computeAppSwitchGraceMs(1.0, TimingPreset.INSTANT))
    }

    @Test
    fun `freshness ttl scales down for hot repos and instant preset`() {
        val hotBalanced = AdaptiveTimingMath.computeOpenFreshnessTtlMs(
            remoteCommitGapEwmaMs = 5 * 60_000.0,
            preset = TimingPreset.BALANCED,
        )
        val idleBalanced = AdaptiveTimingMath.computeOpenFreshnessTtlMs(
            remoteCommitGapEwmaMs = 4 * 60 * 60_000.0,
            preset = TimingPreset.BALANCED,
        )
        val hotInstant = AdaptiveTimingMath.computeOpenFreshnessTtlMs(
            remoteCommitGapEwmaMs = 5 * 60_000.0,
            preset = TimingPreset.INSTANT,
        )
        val hotEco = AdaptiveTimingMath.computeOpenFreshnessTtlMs(
            remoteCommitGapEwmaMs = 5 * 60_000.0,
            preset = TimingPreset.ECO,
        )

        assertEquals(20_000L, hotBalanced)
        assertEquals(600_000L, idleBalanced)
        assertEquals(10_000L, hotInstant)
        assertEquals(30_000L, hotEco)
    }

    @Test
    fun `active window allows cold start and checks neighboring 30 minute slots`() {
        val utc = TimeZone.getTimeZone("UTC")
        val cal9am = Calendar.getInstance(utc).apply {
            set(2026, Calendar.JANUARY, 10, 9, 10, 0)
        }.timeInMillis
        val cal940am = Calendar.getInstance(utc).apply {
            set(2026, Calendar.JANUARY, 10, 9, 40, 0)
        }.timeInMillis
        val cal2am = Calendar.getInstance(utc).apply {
            set(2026, Calendar.JANUARY, 10, 2, 0, 0)
        }.timeInMillis

        val empty = IntArray(AdaptiveTimingMath.HISTOGRAM_SLOTS)
        assertTrue(AdaptiveTimingMath.isActiveWindow(empty, cal2am, utc))

        val trained = IntArray(AdaptiveTimingMath.HISTOGRAM_SLOTS)
        val slot9am = AdaptiveTimingMath.slotForTimestamp(cal9am, utc)
        trained[slot9am] = 5

        assertTrue(AdaptiveTimingMath.isActiveWindow(trained, cal9am, utc))
        assertTrue(AdaptiveTimingMath.isActiveWindow(trained, cal940am, utc))
        assertFalse(AdaptiveTimingMath.isActiveWindow(trained, cal2am, utc))
        assertEquals("09:00–10:00", AdaptiveTimingMath.activeWindowSummary(trained))
    }

    @Test
    fun `histogram round trips through csv serialization`() {
        val original = IntArray(AdaptiveTimingMath.HISTOGRAM_SLOTS)
        original[0] = 2
        original[18] = 7
        original[47] = 1
        val csv = AdaptiveTimingMath.serializeHistogram(original)
        val parsed = AdaptiveTimingMath.parseHistogram(csv)
        assertTrue(original.contentEquals(parsed))
    }
}
