package com.hypr.obsync.git

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class NativeGitInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val executor = ProcessNativeGitExecutor(context, GitBinaryManager(context))

    @Test
    fun bundledGitReportsVersion() = runBlocking {
        val result = executor.run(
            workingDir = null,
            args = listOf("--version"),
            timeoutSeconds = 30L,
        )

        assertEquals(result.combinedOutput, 0, result.exitCode)
        assertTrue("stdout was: ${result.stdout}", result.stdout.contains("git version"))
    }

    @Test
    fun clonesFromLocalBareRepository() = runBlocking {
        val root = File(context.cacheDir, "native-git-test-${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val source = File(root, "source").apply { mkdirs() }
            assertEquals(0, runGit(source, listOf("init")).exitCode)
            File(source, "note.md").writeText("hello from obsync\n")
            assertEquals(0, runGit(source, listOf("add", "note.md")).exitCode)
            assertEquals(0, runGit(source, listOf("commit", "-m", "Initial commit")).exitCode)

            val bare = File(root, "bare.git")
            val bareClone = executor.run(
                workingDir = root,
                args = listOf("clone", "--bare", source.absolutePath, bare.absolutePath),
                timeoutSeconds = 60L,
            )
            assertEquals(bareClone.combinedOutput, 0, bareClone.exitCode)

            val clone = File(root, "clone")
            val cloneResult = executor.run(
                workingDir = root,
                args = listOf("clone", bare.absolutePath, clone.absolutePath),
                timeoutSeconds = 60L,
            )
            assertEquals(cloneResult.combinedOutput, 0, cloneResult.exitCode)
            assertEquals("hello from obsync\n", File(clone, "note.md").readText())
        } finally {
            root.deleteRecursively()
        }
    }

    private suspend fun runGit(workingDir: File, args: List<String>): GitCommandResult = executor.run(
        workingDir = workingDir,
        args = args,
        authorName = "Obsync Test",
        authorEmail = "obsync-test@example.com",
        timeoutSeconds = 60L,
    )
}
