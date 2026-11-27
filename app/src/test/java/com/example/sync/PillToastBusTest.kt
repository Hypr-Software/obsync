package com.example.sync

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PillToastBusTest {

    private class FakeDismissScheduler : PillDismissScheduler {
        var lastDelayMs: Long? = null
        var pendingAction: (() -> Unit)? = null
        var cancelCount: Int = 0
        var scheduleCount: Int = 0

        override fun schedule(delayMs: Long, action: () -> Unit) {
            cancel()
            scheduleCount++
            lastDelayMs = delayMs
            pendingAction = action
        }

        override fun cancel() {
            if (pendingAction != null) {
                cancelCount++
            }
            pendingAction = null
        }

        fun firePending() {
            val action = pendingAction
            pendingAction = null
            action?.invoke()
        }
    }

    private lateinit var scheduler: FakeDismissScheduler
    private var fakeNow = 1_000L

    @Before
    fun setUp() {
        scheduler = FakeDismissScheduler()
        PillToastBus.schedulerForTests = scheduler
        PillToastBus.clockForTests = { fakeNow }
        PillToastBus.setAppInForeground(false)
        PillToastBus.setObsyncWindowActive(false)
        PillToastBus.isAccessibilityOverlayActive.value = true
        PillToastBus.dismiss()
        scheduler.cancelCount = 0
        scheduler.scheduleCount = 0
        scheduler.lastDelayMs = null
    }

    @After
    fun tearDown() {
        PillToastBus.dismiss()
        PillToastBus.schedulerForTests = null
        PillToastBus.clockForTests = null
        PillToastBus.setAppInForeground(false)
        PillToastBus.setObsyncWindowActive(false)
    }

    @Test
    fun `syncing to success transition is synchronous with no null gap`() = runTest {
        val observed = mutableListOf<PillToastEvent?>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            PillToastBus.activeToast.toList(observed)
        }

        val syncRes = PillToastBus.emitInternal("Checking for updates", PillToastTone.SYNCING)
        assertEquals(false, syncRes)
        val syncEvent = PillToastBus.activeToast.value
        assertNotNull(syncEvent)
        assertEquals(PillToastTone.SYNCING, syncEvent!!.tone)

        fakeNow += 50L
        val successRes = PillToastBus.emitInternal("Already up to date", PillToastTone.SUCCESS)
        assertEquals(false, successRes)
        val successEvent = PillToastBus.activeToast.value
        assertNotNull(successEvent)
        assertEquals(PillToastTone.SUCCESS, successEvent!!.tone)
        assertTrue(successEvent.id > syncEvent.id)

        // Observed sequence: initial null, SYNCING, SUCCESS (no intermediate null between them)
        assertEquals(3, observed.size)
        assertNull(observed[0])
        assertEquals(PillToastTone.SYNCING, observed[1]?.tone)
        assertEquals(PillToastTone.SUCCESS, observed[2]?.tone)

        job.cancel()
    }

    @Test
    fun `duplicate active syncing message refreshes timer without duplicating event or id`() = runTest {
        val emitted = mutableListOf<PillToastEvent>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            PillToastBus.events.toList(emitted)
        }

        PillToastBus.emitInternal("Checking for updates", PillToastTone.SYNCING)
        val firstId = PillToastBus.activeToast.value!!.id

        fakeNow += 15L
        val secondRes = PillToastBus.emitInternal("Checking for updates", PillToastTone.SYNCING)
        assertEquals(false, secondRes)
        assertEquals(firstId, PillToastBus.activeToast.value!!.id)
        assertEquals(1, emitted.size)
        assertEquals(2, scheduler.scheduleCount)

        job.cancel()
    }

    @Test
    fun `stale dismiss callback does not clear a newer active toast`() {
        PillToastBus.emitInternal("Checking for updates", PillToastTone.SYNCING)
        val staleDismiss = scheduler.pendingAction
        assertNotNull(staleDismiss)

        PillToastBus.emitInternal("Vault synced", PillToastTone.SUCCESS)
        staleDismiss!!.invoke()

        val active = PillToastBus.activeToast.value
        assertNotNull(active)
        assertEquals("Vault synced", active!!.message)
        assertEquals(PillToastTone.SUCCESS, active.tone)
    }

    @Test
    fun `syncing uses extended safety timeout and rescheduleDismiss respects event id`() {
        PillToastBus.emitInternal("Checking for updates", PillToastTone.SYNCING)
        assertEquals(PillToastBus.SYNCING_SAFETY_TIMEOUT_MS, scheduler.lastDelayMs)
        assertTrue(PillToastBus.SYNCING_SAFETY_TIMEOUT_MS >= 180_000L)

        PillToastBus.emitInternal("Already up to date", PillToastTone.SUCCESS, durationMs = 2_600L)
        val activeId = PillToastBus.activeToast.value!!.id
        PillToastBus.rescheduleDismiss(activeId + 99L, 9_999L)
        assertEquals(2_600L, scheduler.lastDelayMs)

        PillToastBus.rescheduleDismiss(activeId, 2_850L)
        assertEquals(2_850L, scheduler.lastDelayMs)

        scheduler.firePending()
        assertNull(PillToastBus.activeToast.value)
    }

    @Test
    fun `onExternalAppFocused clears stale foreground suppression immediately`() {
        PillToastBus.setAppInForeground(true)
        PillToastBus.setObsyncWindowActive(true)
        assertNull(PillToastBus.emitInternal("Checking for updates", PillToastTone.SYNCING))

        PillToastBus.onExternalAppFocused(clearAppForeground = true)
        assertFalse(PillToastBus.isAppInForeground.value)
        assertFalse(PillToastBus.isObsyncWindowActive.value)

        val res = PillToastBus.emitInternal("Checking for updates", PillToastTone.SYNCING)
        assertEquals(false, res)
        assertEquals("Checking for updates", PillToastBus.activeToast.value?.message)
    }

    @Test
    fun `dismissIfSyncing clears only syncing tone and allows immediate re-emit after dismiss`() {
        PillToastBus.emitInternal("Checking for updates", PillToastTone.SYNCING)
        PillToastBus.dismissIfSyncing()
        assertNull(PillToastBus.activeToast.value)

        // Same message right after dismiss must still emit
        PillToastBus.emitInternal("Checking for updates", PillToastTone.SYNCING)
        assertNotNull(PillToastBus.activeToast.value)

        PillToastBus.emitInternal("Sync failed", PillToastTone.ERROR)
        PillToastBus.dismissIfSyncing()
        assertEquals(PillToastTone.ERROR, PillToastBus.activeToast.value?.tone)
    }

    @Test
    fun `transient system packages filter system overlays without hiding Obsidian or launchers`() {
        assertTrue(ObsidianWatcherCoordinator.isTransientSystemPackage("com.android.systemui"))
        assertTrue(ObsidianWatcherCoordinator.isTransientSystemPackage("android"))
        assertTrue(ObsidianWatcherCoordinator.isTransientSystemPackage("com.google.android.inputmethod.latin"))
        assertTrue(ObsidianWatcherCoordinator.isTransientSystemPackage("com.samsung.android.honeyboard"))
        assertTrue(ObsidianWatcherCoordinator.isTransientSystemPackage("com.google.android.permissioncontroller"))
        assertFalse(ObsidianWatcherCoordinator.isTransientSystemPackage("md.obsidian"))
        assertFalse(ObsidianWatcherCoordinator.isTransientSystemPackage("com.miui.home"))
        assertFalse(ObsidianWatcherCoordinator.isTransientSystemPackage("com.google.android.apps.nexuslauncher"))
    }
}
