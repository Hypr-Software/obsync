package com.hypr.obsync.sync

import android.os.FileObserver
import com.hypr.obsync.sync.timing.VaultDirtyState
import com.hypr.obsync.sync.timing.VaultDirtyTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultDirtyTrackerTest {

    @Test
    fun `ignores git metadata obsidian workspace cache trash and temp files`() {
        assertTrue(VaultDirtyTracker.shouldIgnoreRelativePath(".git/index"))
        assertTrue(VaultDirtyTracker.shouldIgnoreRelativePath(".git/objects/ab/cd"))
        assertTrue(VaultDirtyTracker.shouldIgnoreRelativePath(".obsidian/workspace.json"))
        assertTrue(VaultDirtyTracker.shouldIgnoreRelativePath(".obsidian/workspace-mobile.json"))
        assertTrue(VaultDirtyTracker.shouldIgnoreRelativePath(".obsidian/cache"))
        assertTrue(VaultDirtyTracker.shouldIgnoreRelativePath(".trash/deleted.md"))
        assertTrue(VaultDirtyTracker.shouldIgnoreRelativePath("notes/draft.md.swp"))
        assertTrue(VaultDirtyTracker.shouldIgnoreRelativePath("notes/draft.tmp"))
        assertTrue(VaultDirtyTracker.shouldIgnoreRelativePath("notes/draft.part"))
        assertTrue(VaultDirtyTracker.shouldIgnoreRelativePath(".obsidian/app.lock"))

        assertFalse(VaultDirtyTracker.shouldIgnoreRelativePath("Daily/2026-12-20.md"))
        assertFalse(VaultDirtyTracker.shouldIgnoreRelativePath(".obsidian/app.json"))
    }

    @Test
    fun `generation stamped clearing preserves concurrent writes during push`() {
        var now = 1_000L
        val tracker = VaultDirtyTracker(clockMs = { now })

        tracker.onFileEvent(FileObserver.CLOSE_WRITE, "notes/a.md")
        assertEquals(VaultDirtyState.DIRTY, tracker.snapshot.value.dirtyState)
        assertEquals(1, tracker.snapshot.value.dirtyFileCount)

        val genBeforePush = tracker.captureGeneration()

        // Concurrent edit arrives while commit/push is still running.
        now = 2_000L
        tracker.onFileEvent(FileObserver.CLOSE_WRITE, "notes/b.md")

        val cleared = tracker.markCleanIfGenerationMatches(genBeforePush)
        assertFalse(cleared)
        assertEquals(VaultDirtyState.DIRTY, tracker.snapshot.value.dirtyState)
        assertEquals(2, tracker.snapshot.value.dirtyFileCount)

        // Matching generation clears cleanly.
        val latestGen = tracker.captureGeneration()
        assertTrue(tracker.markCleanIfGenerationMatches(latestGen))
        assertEquals(0, tracker.snapshot.value.dirtyFileCount)
    }

    @Test
    fun `overflow falls back silently to uncertain with watcher inactive`() {
        val tracker = VaultDirtyTracker()
        tracker.onFileEvent(FileObserver.CLOSE_WRITE, "notes/a.md")
        assertEquals(VaultDirtyState.DIRTY, tracker.snapshot.value.dirtyState)

        tracker.onFileEvent(VaultDirtyTracker.IN_Q_OVERFLOW, "")
        assertEquals(VaultDirtyState.UNCERTAIN, tracker.snapshot.value.dirtyState)
        assertFalse(tracker.snapshot.value.watcherActive)
    }

    @Test
    fun `syncFromGitStatus resolves uncertain state cleanly`() {
        val tracker = VaultDirtyTracker()
        val gen = tracker.captureGeneration()

        tracker.syncFromGitStatus(pendingCount = 0, capturedGeneration = gen)
        assertEquals(VaultDirtyState.CLEAN, tracker.snapshot.value.dirtyState)

        tracker.syncFromGitStatus(pendingCount = 3, capturedGeneration = gen)
        assertEquals(VaultDirtyState.DIRTY, tracker.snapshot.value.dirtyState)
        assertEquals(3, tracker.snapshot.value.dirtyFileCount)
    }
}
