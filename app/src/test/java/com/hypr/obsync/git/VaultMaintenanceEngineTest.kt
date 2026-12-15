package com.hypr.obsync.git

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VaultMaintenanceEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createEngine(): VaultMaintenanceEngine = VaultMaintenanceEngine()

    @Test
    fun `parses conflict copy paths with and without extensions`() {
        val engine = createEngine()

        val withExt = engine.parseConflictRelPath("Daily/Note.sync-conflict-20261213-152104.md")
        assertNotNull(withExt)
        assertEquals("Daily/Note.md", withExt?.first)
        assertEquals("20261213-152104", withExt?.second)

        val noExt = engine.parseConflictRelPath("README.sync-conflict-20261213-152104")
        assertNotNull(noExt)
        assertEquals("README", noExt?.first)
        assertEquals("20261213-152104", noExt?.second)
    }

    @Test
    fun `computes accurate line diff between local and remote notes`() {
        val engine = createEngine()
        val diff = engine.computeLineDiff(
            localText = "# Title\nLocal line\nShared footer",
            remoteText = "# Title\nRemote line\nExtra line\nShared footer",
        )

        assertEquals(DiffLineType.CONTEXT, diff[0].type)
        assertEquals("# Title", diff[0].text)
        assertTrue(diff.any { it.type == DiffLineType.REMOVED && it.text == "Local line" })
        assertTrue(diff.any { it.type == DiffLineType.ADDED && it.text == "Remote line" })
        assertTrue(diff.any { it.type == DiffLineType.ADDED && it.text == "Extra line" })
        assertEquals(DiffLineType.CONTEXT, diff.last().type)
        assertEquals("Shared footer", diff.last().text)
    }

    @Test
    fun `scans conflicts and resolves keep local, keep remote, and keep both`() = runBlocking {
        val engine = createEngine()
        val vaultDir = tempFolder.newFolder("vault")
        File(vaultDir, ".git").mkdirs()
        File(vaultDir, ".git/ignored.sync-conflict-20261213-000000.md").writeText("ignored")

        val noteA = File(vaultDir, "NoteA.md").apply { writeText("Local A") }
        val conflictA = File(vaultDir, "NoteA.sync-conflict-20261213-100000.md").apply { writeText("Remote A") }

        val noteB = File(vaultDir, "NoteB.md").apply { writeText("Local B") }
        val conflictB = File(vaultDir, "NoteB.sync-conflict-20261213-100000.md").apply { writeText("Remote B") }

        val noteC = File(vaultDir, "NoteC.md").apply { writeText("Local C") }
        val conflictC = File(vaultDir, "NoteC.sync-conflict-20261213-100000.md").apply { writeText("Remote C") }

        val scanned = engine.scanConflicts(vaultDir)
        assertEquals(3, scanned.size)

        val resA = engine.resolveConflict(vaultDir, scanned[0], ConflictResolutionChoice.KEEP_LOCAL)
        assertTrue(resA.isSuccess)
        assertEquals("Local A", noteA.readText())
        assertFalse(conflictA.exists())

        val resB = engine.resolveConflict(vaultDir, scanned[1], ConflictResolutionChoice.KEEP_REMOTE)
        assertTrue(resB.isSuccess)
        assertEquals("Remote B", noteB.readText())
        assertFalse(conflictB.exists())

        val resC = engine.resolveConflict(vaultDir, scanned[2], ConflictResolutionChoice.KEEP_BOTH)
        assertTrue(resC.isSuccess)
        val mergedText = noteC.readText()
        assertTrue(mergedText.contains("Local C"))
        assertTrue(mergedText.contains("---"))
        assertTrue(mergedText.contains("Remote C"))
        assertFalse(conflictC.exists())

        assertTrue(engine.scanConflicts(vaultDir).isEmpty())
    }

    @Test
    fun `reads adds and removes gitignore patterns cleanly`() = runBlocking {
        val engine = createEngine()
        val vaultDir = tempFolder.newFolder("gitignore_vault")

        assertTrue(engine.readGitignorePatterns(vaultDir).isEmpty())

        val add1 = engine.setGitignorePatternEnabled(
            repoDir = vaultDir,
            rawPattern = ".obsidian/workspace-mobile.json",
            enabled = true,
            customBinaryPath = "",
        )
        assertTrue(add1.isSuccess)

        val add2 = engine.setGitignorePatternEnabled(
            repoDir = vaultDir,
            rawPattern = ".trash/",
            enabled = true,
            customBinaryPath = "",
        )
        assertTrue(add2.isSuccess)

        val patterns = engine.readGitignorePatterns(vaultDir)
        assertEquals(listOf(".obsidian/workspace-mobile.json", ".trash/"), patterns)

        val remove1 = engine.setGitignorePatternEnabled(
            repoDir = vaultDir,
            rawPattern = ".obsidian/workspace-mobile.json",
            enabled = false,
            customBinaryPath = "",
        )
        assertTrue(remove1.isSuccess)
        assertEquals(listOf(".trash/"), engine.readGitignorePatterns(vaultDir))
    }
}
