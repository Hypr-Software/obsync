package com.example.git

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class DiffLineType {
    CONTEXT,
    REMOVED,
    ADDED,
}

data class ConflictDiffLine(
    val type: DiffLineType,
    val text: String,
)

data class ConflictEntry(
    val conflictRelPath: String,
    val primaryRelPath: String,
    val timestampLabel: String,
    val localExists: Boolean,
    val diffLines: List<ConflictDiffLine>,
    val isTooLargeForDiff: Boolean = false,
)

enum class ConflictResolutionChoice {
    KEEP_LOCAL,
    KEEP_REMOTE,
    KEEP_BOTH,
}

data class GitignorePreset(
    val id: String,
    val pattern: String,
    val title: String,
    val description: String,
)

data class PendingChangeItem(
    val statusCode: String,
    val relPath: String,
)

data class AheadBehindCounts(
    val aheadCommits: Int = 0,
    val behindCommits: Int = 0,
)

class VaultMaintenanceEngine(
    private val executor: NativeGitExecutor? = null,
) {
    companion object {
        private val CONFLICT_FILE_REGEX = Regex("""^(.*)\.sync-conflict-([^./\\]+)(\.[^./\\]+)?$""")
        private const val MAX_DIFF_CHARS = 160_000
        private const val MAX_LCS_CELLS = 250_000

        val OBSIDIAN_GITIGNORE_PRESETS = listOf(
            GitignorePreset(
                id = "workspace_mobile",
                pattern = ".obsidian/workspace-mobile.json",
                title = "Mobile workspace",
                description = "Stops open-tab and scroll state commits on Android",
            ),
            GitignorePreset(
                id = "workspace_desktop",
                pattern = ".obsidian/workspace.json",
                title = "Desktop workspace",
                description = "Avoids pane-layout conflicts with desktop Obsidian",
            ),
            GitignorePreset(
                id = "obsidian_cache",
                pattern = ".obsidian/cache",
                title = "Obsidian cache",
                description = "Ignores local metadata cache files",
            ),
            GitignorePreset(
                id = "obsidian_trash",
                pattern = ".trash/",
                title = "Vault trash",
                description = "Keeps deleted notes in .trash/ local only",
            ),
            GitignorePreset(
                id = "ds_store",
                pattern = ".DS_Store",
                title = "Finder metadata",
                description = "Ignores macOS .DS_Store files",
            ),
        )
    }

    suspend fun listPendingChanges(repoDir: File, customBinaryPath: String): List<PendingChangeItem> {
        val gitExec = executor ?: return emptyList()
        if (!File(repoDir, ".git").exists()) return emptyList()
        val res = gitExec.run(
            repoDir,
            listOf("status", "--porcelain"),
            customBinaryPath = customBinaryPath,
        )
        if (!res.isSuccess) return emptyList()
        return res.stdout.lines()
            .filter { it.length >= 4 }
            .map { line ->
                val code = line.substring(0, 2).trim().ifBlank { "?" }
                val path = line.substring(3).trim().removeSurrounding("\"")
                PendingChangeItem(statusCode = code, relPath = path)
            }
    }

    suspend fun readAheadBehindCounts(
        repoDir: File,
        defaultBranch: String,
        customBinaryPath: String,
    ): AheadBehindCounts {
        val gitExec = executor ?: return AheadBehindCounts()
        if (!File(repoDir, ".git").exists() || defaultBranch.isBlank()) return AheadBehindCounts()
        val res = gitExec.run(
            repoDir,
            listOf("rev-list", "--left-right", "--count", "HEAD...refs/remotes/origin/$defaultBranch"),
            customBinaryPath = customBinaryPath,
        )
        if (!res.isSuccess) return AheadBehindCounts()
        val parts = res.stdout.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val ahead = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val behind = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return AheadBehindCounts(aheadCommits = ahead, behindCommits = behind)
    }

    suspend fun scanConflicts(repoDir: File): List<ConflictEntry> = withContext(Dispatchers.IO) {
        if (!repoDir.exists() || !repoDir.isDirectory) return@withContext emptyList()
        val conflictFiles = repoDir.walkTopDown()
            .onEnter { dir -> dir.name != ".git" }
            .filter { it.isFile && it.name.contains(".sync-conflict-") }
            .sortedBy { it.relativeTo(repoDir).invariantSeparatorsPath }
            .toList()

        conflictFiles.mapNotNull { conflictFile ->
            val relPath = conflictFile.relativeTo(repoDir).invariantSeparatorsPath
            val parsed = parseConflictRelPath(relPath) ?: return@mapNotNull null
            val (primaryRel, stamp) = parsed
            val primaryFile = File(repoDir, primaryRel)
            val localExists = primaryFile.exists() && primaryFile.isFile

            val tooLarge = conflictFile.length() > MAX_DIFF_CHARS ||
                (localExists && primaryFile.length() > MAX_DIFF_CHARS)

            val diffLines = if (tooLarge) {
                emptyList()
            } else {
                val localText = if (localExists) runCatching { primaryFile.readText() }.getOrDefault("") else ""
                val remoteText = runCatching { conflictFile.readText() }.getOrDefault("")
                computeLineDiff(localText, remoteText)
            }

            ConflictEntry(
                conflictRelPath = relPath,
                primaryRelPath = primaryRel,
                timestampLabel = stamp,
                localExists = localExists,
                diffLines = diffLines,
                isTooLargeForDiff = tooLarge,
            )
        }
    }

    suspend fun resolveConflict(
        repoDir: File,
        entry: ConflictEntry,
        choice: ConflictResolutionChoice,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val conflictFile = File(repoDir, entry.conflictRelPath)
            val primaryFile = File(repoDir, entry.primaryRelPath)

            when (choice) {
                ConflictResolutionChoice.KEEP_LOCAL -> {
                    if (conflictFile.exists() && !conflictFile.delete()) {
                        error("Unable to delete conflict copy ${entry.conflictRelPath}")
                    }
                    "Kept local version of ${primaryFile.name}"
                }

                ConflictResolutionChoice.KEEP_REMOTE -> {
                    if (!conflictFile.exists()) {
                        error("Conflict copy ${entry.conflictRelPath} is missing")
                    }
                    primaryFile.parentFile?.mkdirs()
                    primaryFile.writeBytes(conflictFile.readBytes())
                    if (!conflictFile.delete()) {
                        error("Updated ${primaryFile.name}, but could not remove conflict copy")
                    }
                    "Restored incoming version for ${primaryFile.name}"
                }

                ConflictResolutionChoice.KEEP_BOTH -> {
                    if (!conflictFile.exists()) {
                        error("Conflict copy ${entry.conflictRelPath} is missing")
                    }
                    val localText = if (primaryFile.exists()) primaryFile.readText() else ""
                    val remoteText = conflictFile.readText()
                    val merged = buildString {
                        if (localText.isNotBlank()) {
                            append(localText.trimEnd())
                            append("\n\n---\n\n")
                        }
                        append(remoteText.trimEnd())
                        append('\n')
                    }
                    primaryFile.parentFile?.mkdirs()
                    primaryFile.writeText(merged)
                    if (!conflictFile.delete()) {
                        error("Merged ${primaryFile.name}, but could not remove conflict copy")
                    }
                    "Merged both versions into ${primaryFile.name}"
                }
            }
        }
    }

    suspend fun readGitignorePatterns(repoDir: File): List<String> = withContext(Dispatchers.IO) {
        val gitignore = File(repoDir, ".gitignore")
        if (!gitignore.exists() || !gitignore.isFile) return@withContext emptyList()
        gitignore.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .distinct()
    }

    suspend fun setGitignorePatternEnabled(
        repoDir: File,
        rawPattern: String,
        enabled: Boolean,
        customBinaryPath: String,
    ): Result<Boolean> {
        val pattern = rawPattern.trim()
        if (pattern.isEmpty()) {
            return Result.failure(IllegalArgumentException("Ignore pattern cannot be empty."))
        }

        val updated = withContext(Dispatchers.IO) {
            runCatching {
                val gitignore = File(repoDir, ".gitignore")
                val existingLines = if (gitignore.exists()) {
                    gitignore.readLines().toMutableList()
                } else {
                    mutableListOf()
                }

                if (enabled) {
                    val alreadyExists = existingLines.any { it.trim() == pattern }
                    if (!alreadyExists) {
                        if (existingLines.isNotEmpty() && existingLines.last().isNotBlank()) {
                            // Preserve clean separation only if needed; append directly
                        }
                        existingLines.add(pattern)
                        writeLinesCleanly(gitignore, existingLines)
                    }
                } else {
                    val removed = existingLines.removeAll { it.trim() == pattern }
                    if (removed) {
                        writeLinesCleanly(gitignore, existingLines)
                    }
                }
                true
            }
        }

        if (updated.isFailure) return updated

        // When enabling a rule, untrack already-committed matches from Git index while keeping local files
        if (enabled && File(repoDir, ".git").exists()) {
            val pathspec = pattern.trimEnd('/').ifBlank { pattern }
            executor?.run(
                workingDir = repoDir,
                args = listOf("rm", "--cached", "-r", "--ignore-unmatch", "--", pathspec),
                customBinaryPath = customBinaryPath,
            )
        }
        return Result.success(true)
    }

    private fun writeLinesCleanly(file: File, lines: List<String>) {
        file.parentFile?.mkdirs()
        if (lines.isEmpty()) {
            file.writeText("")
        } else {
            file.writeText(lines.joinToString("\n") + "\n")
        }
    }

    internal fun parseConflictRelPath(relPath: String): Pair<String, String>? {
        val match = CONFLICT_FILE_REGEX.matchEntire(relPath) ?: return null
        val prefix = match.groupValues[1]
        val stamp = match.groupValues[2]
        val ext = match.groupValues[3]
        return "$prefix$ext" to stamp
    }

    internal fun computeLineDiff(localText: String, remoteText: String): List<ConflictDiffLine> {
        val localLines = if (localText.isEmpty()) emptyList() else localText.lines()
        val remoteLines = if (remoteText.isEmpty()) emptyList() else remoteText.lines()

        var prefix = 0
        while (prefix < localLines.size && prefix < remoteLines.size && localLines[prefix] == remoteLines[prefix]) {
            prefix++
        }

        var suffix = 0
        while (
            suffix < (localLines.size - prefix) &&
            suffix < (remoteLines.size - prefix) &&
            localLines[localLines.size - 1 - suffix] == remoteLines[remoteLines.size - 1 - suffix]
        ) {
            suffix++
        }

        val result = mutableListOf<ConflictDiffLine>()
        for (i in 0 until prefix) {
            result.add(ConflictDiffLine(DiffLineType.CONTEXT, localLines[i]))
        }

        val localMid = localLines.subList(prefix, localLines.size - suffix)
        val remoteMid = remoteLines.subList(prefix, remoteLines.size - suffix)

        if (localMid.isEmpty() && remoteMid.isEmpty()) {
            return result
        }

        val m = localMid.size
        val n = remoteMid.size
        if (m.toLong() * n.toLong() <= MAX_LCS_CELLS) {
            val dp = Array(m + 1) { IntArray(n + 1) }
            for (i in m - 1 downTo 0) {
                for (j in n - 1 downTo 0) {
                    dp[i][j] = if (localMid[i] == remoteMid[j]) {
                        dp[i + 1][j + 1] + 1
                    } else {
                        maxOf(dp[i + 1][j], dp[i][j + 1])
                    }
                }
            }
            var i = 0
            var j = 0
            while (i < m && j < n) {
                when {
                    localMid[i] == remoteMid[j] -> {
                        result.add(ConflictDiffLine(DiffLineType.CONTEXT, localMid[i]))
                        i++
                        j++
                    }

                    dp[i + 1][j] >= dp[i][j + 1] -> {
                        result.add(ConflictDiffLine(DiffLineType.REMOVED, localMid[i]))
                        i++
                    }

                    else -> {
                        result.add(ConflictDiffLine(DiffLineType.ADDED, remoteMid[j]))
                        j++
                    }
                }
            }
            while (i < m) {
                result.add(ConflictDiffLine(DiffLineType.REMOVED, localMid[i++]))
            }
            while (j < n) {
                result.add(ConflictDiffLine(DiffLineType.ADDED, remoteMid[j++]))
            }
        } else {
            localMid.forEach { result.add(ConflictDiffLine(DiffLineType.REMOVED, it)) }
            remoteMid.forEach { result.add(ConflictDiffLine(DiffLineType.ADDED, it)) }
        }

        val suffixStart = localLines.size - suffix
        for (k in suffixStart until localLines.size) {
            result.add(ConflictDiffLine(DiffLineType.CONTEXT, localLines[k]))
        }
        return result
    }
}
