package com.hypr.obsync.engine

import kotlin.math.max

/**
 * Deterministic, zero-data-loss conflict classification and 3-way merge engine.
 * Shared identically by real native Git merges and local SAF folder scans.
 */
object ObsyncConflictEngine {

    private val BINARY_EXTENSIONS = setOf(
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "heic",
        "pdf", "zip", "tar", "gz", "7z", "mp3", "m4a", "wav", "ogg",
        "mp4", "mov", "mkv", "webm", "db", "sqlite", "woff", "woff2", "ttf",
    )

    private val MARKER_START_REGEX = Regex("""^<{7}(?: (.*))?$""")
    private val MARKER_MID = "======="
    private val MARKER_END_REGEX = Regex("""^>{7}(?: (.*))?$""")

    fun isBinaryPath(path: String): Boolean {
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext in BINARY_EXTENSIONS
    }

    fun detectLineEndingStyle(text: String): LineEndingStyle {
        val hasCrlf = text.contains("\r\n")
        val stripped = text.replace("\r\n", "")
        val hasLf = stripped.contains('\n')
        return when {
            hasCrlf && hasLf -> LineEndingStyle.MIXED
            hasCrlf -> LineEndingStyle.CRLF
            hasLf -> LineEndingStyle.LF
            else -> LineEndingStyle.NONE
        }
    }

    fun normalizeLineEndings(text: String): String =
        text.replace("\r\n", "\n").replace('\r', '\n')

    fun hasRawConflictMarkers(text: String): Boolean =
        text.lines().any { MARKER_START_REGEX.matches(it) } &&
            text.lines().any { it.trim() == MARKER_MID } &&
            text.lines().any { MARKER_END_REGEX.matches(it) }

    /**
     * Evaluates Base vs. Current (Phone) vs. Incoming (Desktop) state and produces
     * a safe, deterministic resolution plan that never discards user-authored content.
     */
    fun analyzeAndResolve(input: ConflictInput): ConflictResolutionPlan {
        // 1. Interrupted Git operation recovery (rebase/merge/cherry-pick/stash-pop)
        if (input.hasInterruptedOp) {
            val safeText = input.currentContent.orEmpty()
            return ConflictResolutionPlan(
                conflictType = ConflictType.INTERRUPTED_STATE,
                status = ConflictResolutionStatus.AUTO_RESOLVED,
                strategyLabel = "Safe Rebase Recovery",
                summary = "Cleared stale lock and aborted interrupted Git state while preserving local edits.",
                resolvedContent = safeText,
                targetPath = input.filePath,
                requiresUserAttention = false,
            )
        }

        // 2. Binary file collision — never run text merge or insert conflict markers
        if (input.isBinary || isBinaryPath(input.filePath)) {
            val secondary = buildConflictCopyPath(input.filePath, "desktop")
            return ConflictResolutionPlan(
                conflictType = ConflictType.BINARY_CONFLICT,
                status = ConflictResolutionStatus.NEEDS_REVIEW,
                strategyLabel = "Binary Safe-Keep",
                summary = "Preserved both binary files without text merging. Pick which version to keep.",
                resolvedContent = input.currentContent.orEmpty(),
                targetPath = input.filePath,
                secondaryFilePath = secondary,
                secondaryFileContent = input.incomingContent,
                requiresUserAttention = true,
                warnings = listOf("Binary assets cannot be line-merged."),
            )
        }

        // 3. Case-only rename or file/directory type collision
        if (input.hasCaseCollision || input.hasTypeCollision) {
            val secondary = input.secondaryPath.ifBlank { buildConflictCopyPath(input.filePath, "desktop") }
            val reason = if (input.hasTypeCollision) {
                "One side replaced a file with a folder at the same path."
            } else {
                "Desktop and phone use different letter casing for the same filename."
            }
            return ConflictResolutionPlan(
                conflictType = ConflictType.CASE_OR_TYPE_COLLISION,
                status = ConflictResolutionStatus.NEEDS_REVIEW,
                strategyLabel = "Path Isolation",
                summary = "$reason Both versions were kept separately to prevent silent overwrite.",
                resolvedContent = input.currentContent.orEmpty(),
                targetPath = input.filePath,
                secondaryFilePath = secondary,
                secondaryFileContent = input.incomingContent,
                requiresUserAttention = true,
                warnings = listOf("Android/Windows filesystems may treat differing case as one file."),
            )
        }

        val rawBase = input.baseContent
        val rawCurrent = input.currentContent
        val rawIncoming = input.incomingContent

        val base = rawBase?.let { if (input.autoNormalizeLineEndings) normalizeLineEndings(it) else it }
        val current = rawCurrent?.let { if (input.autoNormalizeLineEndings) normalizeLineEndings(it) else it }
        val incoming = rawIncoming?.let { if (input.autoNormalizeLineEndings) normalizeLineEndings(it) else it }

        // 4. Rename/Move on Desktop + Edit old location on Phone
        if (input.isRenamedOnRemote && input.secondaryPath.isNotBlank()) {
            val newPath = input.secondaryPath
            val safeBase = base.orEmpty()
            val safeCurrent = current.orEmpty()
            val safeIncoming = incoming.orEmpty()
            val merged = mergeThreeWay(safeBase, safeCurrent, safeIncoming)
            return if (merged.conflictCount == 0) {
                ConflictResolutionPlan(
                    conflictType = ConflictType.MOVE_EDIT,
                    status = ConflictResolutionStatus.AUTO_RESOLVED,
                    strategyLabel = "Move + Edit Replay",
                    summary = "Re-applied phone edits cleanly onto desktop's moved path ($newPath) and saved a backup.",
                    resolvedContent = merged.resolvedText,
                    targetPath = newPath,
                    secondaryFilePath = input.filePath,
                    secondaryFileContent = null,
                    hunks = merged.hunks,
                    requiresUserAttention = false,
                    autoMergedHunkCount = merged.autoMergedCount,
                )
            } else {
                ConflictResolutionPlan(
                    conflictType = ConflictType.MOVE_EDIT,
                    status = ConflictResolutionStatus.NEEDS_REVIEW,
                    strategyLabel = "Move + Edit (Overlap)",
                    summary = "Desktop moved this note to $newPath and both sides edited the same lines. Review hunks to finish.",
                    resolvedContent = safeCurrent,
                    targetPath = newPath,
                    secondaryFilePath = buildConflictCopyPath(newPath, "phone"),
                    secondaryFileContent = safeCurrent,
                    hunks = merged.hunks,
                    requiresUserAttention = true,
                    autoMergedHunkCount = merged.autoMergedCount,
                    conflictHunkCount = merged.conflictCount,
                )
            }
        }

        // 5. Delete vs. Edit collision
        if (input.isDeletedOnRemote || input.isDeletedLocally) {
            val survivingSide = if (input.isDeletedOnRemote) current.orEmpty() else incoming.orEmpty()
            val matchesBase = base != null && survivingSide.trimEnd() == base.trimEnd()
            if (matchesBase) {
                return ConflictResolutionPlan(
                    conflictType = ConflictType.DELETE_EDIT,
                    status = ConflictResolutionStatus.AUTO_RESOLVED,
                    strategyLabel = "Safe Delete (Unedited)",
                    summary = "Other side had no edits beyond base, so deletion was applied after snapshotting.",
                    resolvedContent = "",
                    targetPath = input.filePath,
                    requiresUserAttention = false,
                )
            }
            val whoDeleted = if (input.isDeletedOnRemote) "Desktop deleted" else "Phone deleted"
            val whoEdited = if (input.isDeletedOnRemote) "phone edited" else "desktop edited"
            return ConflictResolutionPlan(
                conflictType = ConflictType.DELETE_EDIT,
                status = ConflictResolutionStatus.NEEDS_REVIEW,
                strategyLabel = "Resurrect & Review",
                summary = "$whoDeleted this file, but $whoEdited it. Content is preserved safely pending your choice.",
                resolvedContent = survivingSide,
                targetPath = input.filePath,
                secondaryFilePath = if (input.isDeletedOnRemote) "" else buildConflictCopyPath(input.filePath, "desktop"),
                secondaryFileContent = if (input.isDeletedOnRemote) null else survivingSide,
                hunks = listOf(
                    MergeHunk(
                        id = 0,
                        type = ConflictHunkType.CONFLICT,
                        baseLines = base?.lines().orEmpty(),
                        localLines = current?.lines().orEmpty(),
                        incomingLines = incoming?.lines().orEmpty(),
                        selectedChoice = if (input.isDeletedOnRemote) HunkChoice.PHONE else HunkChoice.DESKTOP,
                    ),
                ),
                requiresUserAttention = true,
                conflictHunkCount = 1,
                warnings = listOf("Zero data loss: edited note was NOT deleted."),
            )
        }

        val currentText = current.orEmpty()
        val incomingText = incoming.orEmpty()

        // 6. Format / line-ending / trailing-whitespace-only noise
        val currentRaw = rawCurrent.orEmpty()
        val incomingRaw = rawIncoming.orEmpty()
        if (currentRaw != incomingRaw && isWhitespaceOrLineEndingOnly(currentRaw, incomingRaw)) {
            return ConflictResolutionPlan(
                conflictType = ConflictType.FORMAT_NOISE,
                status = ConflictResolutionStatus.AUTO_RESOLVED,
                strategyLabel = "CRLF / Space Normalized",
                summary = "Only line endings or trailing whitespace differed. Normalized cleanly to LF.",
                resolvedContent = normalizeLineEndings(currentRaw),
                targetPath = input.filePath,
                requiresUserAttention = false,
            )
        }

        // 7. Add / Add (both created same filename independently)
        if (input.isBothAdded || base == null) {
            if (currentText == incomingText) {
                return ConflictResolutionPlan(
                    conflictType = ConflictType.ADD_ADD_IDENTICAL,
                    status = ConflictResolutionStatus.AUTO_RESOLVED,
                    strategyLabel = "Identical New File",
                    summary = "Both devices created the same note with identical text. Kept one clean copy.",
                    resolvedContent = currentText,
                    targetPath = input.filePath,
                    requiresUserAttention = false,
                )
            }
            val secondary = buildConflictCopyPath(input.filePath, "desktop")
            return ConflictResolutionPlan(
                conflictType = ConflictType.ADD_ADD_DIVERGENT,
                status = ConflictResolutionStatus.NEEDS_REVIEW,
                strategyLabel = "Keep Both Copies",
                summary = "Both devices created '${input.filePath}' with different content. Kept phone version and saved desktop copy.",
                resolvedContent = currentText,
                targetPath = input.filePath,
                secondaryFilePath = secondary,
                secondaryFileContent = incomingText,
                hunks = listOf(
                    MergeHunk(
                        id = 0,
                        type = ConflictHunkType.CONFLICT,
                        baseLines = emptyList(),
                        localLines = currentText.lines(),
                        incomingLines = incomingText.lines(),
                        selectedChoice = HunkChoice.BOTH_PHONE_FIRST,
                    ),
                ),
                requiresUserAttention = true,
                conflictHunkCount = 1,
            )
        }

        // 8. Identical edits after normalization
        if (currentText == incomingText) {
            return ConflictResolutionPlan(
                conflictType = ConflictType.FORMAT_NOISE,
                status = ConflictResolutionStatus.AUTO_RESOLVED,
                strategyLabel = "Converged Edit",
                summary = "Both devices arrived at identical note content. Resolved cleanly with zero duplicates.",
                resolvedContent = currentText,
                targetPath = input.filePath,
                requiresUserAttention = false,
            )
        }

        // 9. Modify / Modify — attempt deterministic 3-way hunk merge
        val mergeResult = mergeThreeWay(base, currentText, incomingText)
        return if (mergeResult.conflictCount == 0) {
            ConflictResolutionPlan(
                conflictType = ConflictType.MODIFY_DISJOINT,
                status = ConflictResolutionStatus.AUTO_RESOLVED,
                strategyLabel = "3-Way Auto-Merge",
                summary = "Merged ${mergeResult.autoMergedCount} non-overlapping edit section(s) cleanly with zero markers.",
                resolvedContent = mergeResult.resolvedText,
                targetPath = input.filePath,
                hunks = mergeResult.hunks,
                requiresUserAttention = false,
                autoMergedHunkCount = mergeResult.autoMergedCount,
            )
        } else {
            val secondary = buildConflictCopyPath(input.filePath, "desktop")
            ConflictResolutionPlan(
                conflictType = ConflictType.MODIFY_OVERLAP,
                status = ConflictResolutionStatus.NEEDS_REVIEW,
                strategyLabel = "Hunk Review Required",
                summary = "${mergeResult.conflictCount} overlapping edit(s) found. Safe backup created — pick per hunk or keep both.",
                resolvedContent = currentText,
                targetPath = input.filePath,
                secondaryFilePath = secondary,
                secondaryFileContent = incomingText,
                hunks = mergeResult.hunks,
                requiresUserAttention = true,
                autoMergedHunkCount = mergeResult.autoMergedCount,
                conflictHunkCount = mergeResult.conflictCount,
            )
        }
    }

    fun applyManualResolution(
        currentContent: String,
        incomingContent: String,
        action: ManualResolutionAction,
        hunks: List<MergeHunk> = emptyList(),
        hunkChoices: Map<Int, HunkChoice> = emptyMap(),
    ): String = when (action) {
        ManualResolutionAction.KEEP_PHONE -> normalizeLineEndings(currentContent)
        ManualResolutionAction.KEEP_DESKTOP -> normalizeLineEndings(incomingContent)
        ManualResolutionAction.KEEP_BOTH -> mergeBothWithDivider(currentContent, incomingContent)
        ManualResolutionAction.APPLY_HUNKS -> {
            if (hunks.isEmpty()) {
                mergeBothWithDivider(currentContent, incomingContent)
            } else {
                renderHunks(hunks, hunkChoices)
            }
        }
    }

    fun mergeBothWithDivider(localText: String, incomingText: String): String {
        val local = normalizeLineEndings(localText).trimEnd()
        val incoming = normalizeLineEndings(incomingText).trimEnd()
        return buildString {
            if (local.isNotEmpty()) {
                append(local)
                append("\n\n---\n<!-- desktop incoming copy -->\n\n")
            }
            if (incoming.isNotEmpty()) {
                append(incoming)
            }
            append('\n')
        }
    }

    fun renderHunks(
        hunks: List<MergeHunk>,
        choices: Map<Int, HunkChoice> = emptyMap(),
    ): String {
        val out = mutableListOf<String>()
        for (hunk in hunks) {
            when (hunk.type) {
                ConflictHunkType.COMMON -> out.addAll(hunk.baseLines)
                ConflictHunkType.AUTO_LOCAL -> out.addAll(hunk.localLines)
                ConflictHunkType.AUTO_INCOMING -> out.addAll(hunk.incomingLines)
                ConflictHunkType.CONFLICT -> {
                    when (choices[hunk.id] ?: hunk.selectedChoice) {
                        HunkChoice.PHONE -> out.addAll(hunk.localLines)
                        HunkChoice.DESKTOP -> out.addAll(hunk.incomingLines)
                        HunkChoice.BOTH_PHONE_FIRST -> {
                            out.addAll(hunk.localLines)
                            if (hunk.localLines.isNotEmpty() && hunk.incomingLines.isNotEmpty()) {
                                out.add("---")
                            }
                            out.addAll(hunk.incomingLines)
                        }
                        HunkChoice.BOTH_DESKTOP_FIRST -> {
                            out.addAll(hunk.incomingLines)
                            if (hunk.localLines.isNotEmpty() && hunk.incomingLines.isNotEmpty()) {
                                out.add("---")
                            }
                            out.addAll(hunk.localLines)
                        }
                    }
                }
            }
        }
        return if (out.isEmpty()) "" else out.joinToString("\n")
    }

    /**
     * Parses raw Git conflict markers (`<<<<<<<` / `=======` / `>>>>>>>`) into reviewable hunks.
     */
    fun parseRawConflictMarkers(content: String): Pair<List<MergeHunk>, Boolean> {
        val lines = normalizeLineEndings(content).lines()
        val hunks = mutableListOf<MergeHunk>()
        val commonBuf = mutableListOf<String>()
        var idx = 0
        var nextId = 0
        var foundConflict = false

        fun flushCommon() {
            if (commonBuf.isNotEmpty()) {
                hunks += MergeHunk(
                    id = nextId++,
                    type = ConflictHunkType.COMMON,
                    baseLines = commonBuf.toList(),
                    localLines = commonBuf.toList(),
                    incomingLines = commonBuf.toList(),
                )
                commonBuf.clear()
            }
        }

        while (idx < lines.size) {
            if (MARKER_START_REGEX.matches(lines[idx])) {
                val startIdx = idx
                val localBuf = mutableListOf<String>()
                val incomingBuf = mutableListOf<String>()
                idx++
                while (idx < lines.size && lines[idx].trim() != MARKER_MID) {
                    localBuf += lines[idx]
                    idx++
                }
                if (idx < lines.size && lines[idx].trim() == MARKER_MID) {
                    idx++
                    while (idx < lines.size && !MARKER_END_REGEX.matches(lines[idx])) {
                        incomingBuf += lines[idx]
                        idx++
                    }
                    if (idx < lines.size && MARKER_END_REGEX.matches(lines[idx])) {
                        flushCommon()
                        foundConflict = true
                        hunks += MergeHunk(
                            id = nextId++,
                            type = ConflictHunkType.CONFLICT,
                            baseLines = emptyList(),
                            localLines = localBuf,
                            incomingLines = incomingBuf,
                            selectedChoice = HunkChoice.PHONE,
                        )
                        idx++
                        continue
                    }
                }
                // Malformed marker block: treat literally to avoid data loss
                idx = startIdx
            }
            commonBuf += lines[idx]
            idx++
        }
        flushCommon()
        return hunks to foundConflict
    }

    fun buildConflictCopyPath(originalRelPath: String, suffix: String): String =
        ConflictFileUtils.buildConflictCopyPath(originalRelPath, suffix)

    private fun isWhitespaceOrLineEndingOnly(a: String, b: String): Boolean {
        val normA = normalizeLineEndings(a).lines().joinToString("\n") { it.trimEnd() }.trimEnd()
        val normB = normalizeLineEndings(b).lines().joinToString("\n") { it.trimEnd() }.trimEnd()
        return normA == normB
    }

    private data class ThreeWayMergeResult(
        val hunks: List<MergeHunk>,
        val resolvedText: String,
        val autoMergedCount: Int,
        val conflictCount: Int,
    )

    private data class LineEdit(
        val baseStart: Int,
        val baseEnd: Int,
        val replacement: List<String>,
    )

    /**
     * Pure Kotlin anchor-based 3-way merge aligned against common `base` lines.
     * Edits targeting disjoint base ranges merge automatically; overlapping edits produce conflict hunks.
     */
    private fun mergeThreeWay(base: String, local: String, incoming: String): ThreeWayMergeResult {
        val baseLines = splitLinesPreservingEmpty(base)
        val localLines = splitLinesPreservingEmpty(local)
        val incomingLines = splitLinesPreservingEmpty(incoming)

        val localEdits = computeBaseEdits(baseLines, localLines)
        val incomingEdits = computeBaseEdits(baseLines, incomingLines)

        val hunks = mutableListOf<MergeHunk>()
        var nextId = 0
        var autoMerged = 0
        var conflicts = 0

        var cursor = 0
        var li = 0
        var ii = 0

        while (li < localEdits.size || ii < incomingEdits.size) {
            val lEdit = localEdits.getOrNull(li)
            val iEdit = incomingEdits.getOrNull(ii)

            val nextStart = when {
                lEdit == null -> iEdit!!.baseStart
                iEdit == null -> lEdit.baseStart
                else -> minOf(lEdit.baseStart, iEdit.baseStart)
            }

            if (nextStart > cursor) {
                val common = baseLines.subList(cursor, nextStart)
                hunks += MergeHunk(nextId++, ConflictHunkType.COMMON, common, common, common)
                cursor = nextStart
            }

            val lActive = lEdit != null && lEdit.baseStart <= cursor
            val iActive = iEdit != null && iEdit.baseStart <= cursor

            when {
                lActive && !iActive -> {
                    val bSlice = baseLines.subList(lEdit.baseStart, lEdit.baseEnd)
                    hunks += MergeHunk(nextId++, ConflictHunkType.AUTO_LOCAL, bSlice, lEdit.replacement, bSlice)
                    autoMerged++
                    cursor = lEdit.baseEnd
                    li++
                }

                iActive && !lActive -> {
                    val bSlice = baseLines.subList(iEdit.baseStart, iEdit.baseEnd)
                    hunks += MergeHunk(nextId++, ConflictHunkType.AUTO_INCOMING, bSlice, bSlice, iEdit.replacement)
                    autoMerged++
                    cursor = iEdit.baseEnd
                    ii++
                }

                lActive && iActive -> {
                    // Expand overlapping window until both edit chains disengage cleanly
                    var regionEnd = max(lEdit.baseEnd, iEdit.baseEnd)
                    val lGroup = mutableListOf(lEdit)
                    val iGroup = mutableListOf(iEdit)
                    li++
                    ii++
                    var expanded = true
                    while (expanded) {
                        expanded = false
                        val nextL = localEdits.getOrNull(li)
                        if (nextL != null && nextL.baseStart < regionEnd) {
                            lGroup += nextL
                            regionEnd = max(regionEnd, nextL.baseEnd)
                            li++
                            expanded = true
                        }
                        val nextI = incomingEdits.getOrNull(ii)
                        if (nextI != null && nextI.baseStart < regionEnd) {
                            iGroup += nextI
                            regionEnd = max(regionEnd, nextI.baseEnd)
                            ii++
                            expanded = true
                        }
                    }

                    val bSlice = baseLines.subList(cursor, regionEnd)
                    val localRegion = applyEditsToSlice(baseLines, cursor, regionEnd, lGroup)
                    val incomingRegion = applyEditsToSlice(baseLines, cursor, regionEnd, iGroup)

                    if (localRegion == incomingRegion) {
                        hunks += MergeHunk(nextId++, ConflictHunkType.AUTO_LOCAL, bSlice, localRegion, incomingRegion)
                        autoMerged++
                    } else if (localRegion == bSlice) {
                        hunks += MergeHunk(nextId++, ConflictHunkType.AUTO_INCOMING, bSlice, bSlice, incomingRegion)
                        autoMerged++
                    } else if (incomingRegion == bSlice) {
                        hunks += MergeHunk(nextId++, ConflictHunkType.AUTO_LOCAL, bSlice, localRegion, bSlice)
                        autoMerged++
                    } else {
                        hunks += MergeHunk(
                            id = nextId++,
                            type = ConflictHunkType.CONFLICT,
                            baseLines = bSlice,
                            localLines = localRegion,
                            incomingLines = incomingRegion,
                            selectedChoice = HunkChoice.PHONE,
                        )
                        conflicts++
                    }
                    cursor = regionEnd
                }
            }
        }

        if (cursor < baseLines.size) {
            val tail = baseLines.subList(cursor, baseLines.size)
            hunks += MergeHunk(nextId, ConflictHunkType.COMMON, tail, tail, tail)
        }

        val resolved = if (conflicts == 0) renderHunks(hunks) else local
        return ThreeWayMergeResult(
            hunks = hunks,
            resolvedText = resolved,
            autoMergedCount = autoMerged,
            conflictCount = conflicts,
        )
    }

    private fun applyEditsToSlice(
        baseLines: List<String>,
        start: Int,
        end: Int,
        edits: List<LineEdit>,
    ): List<String> {
        val out = mutableListOf<String>()
        var c = start
        for (edit in edits) {
            if (edit.baseStart > c) {
                out.addAll(baseLines.subList(c, edit.baseStart))
            }
            out.addAll(edit.replacement)
            c = edit.baseEnd
        }
        if (c < end) {
            out.addAll(baseLines.subList(c, end))
        }
        return out
    }

    private fun computeBaseEdits(base: List<String>, target: List<String>): List<LineEdit> {
        if (base == target) return emptyList()
        val m = base.size
        val n = target.size

        // Guard memory for very large notes by falling back to a single whole-file edit
        if (m.toLong() * n.toLong() > 200_000L) {
            return listOf(LineEdit(0, m, target))
        }

        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (base[i] == target[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    max(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val edits = mutableListOf<LineEdit>()
        var i = 0
        var j = 0
        while (i < m || j < n) {
            if (i < m && j < n && base[i] == target[j]) {
                i++
                j++
                continue
            }
            val editBaseStart = i
            val editTargetStart = j
            while (i < m || j < n) {
                if (i < m && j < n && base[i] == target[j]) {
                    break
                } else if (i < m && (j == n || dp[i + 1][j] >= dp[i][j + 1])) {
                    i++
                } else {
                    j++
                }
            }
            edits += LineEdit(
                baseStart = editBaseStart,
                baseEnd = i,
                replacement = target.subList(editTargetStart, j),
            )
        }
        return edits
    }

    private fun splitLinesPreservingEmpty(text: String): List<String> =
        if (text.isEmpty()) emptyList() else text.split('\n')
}
