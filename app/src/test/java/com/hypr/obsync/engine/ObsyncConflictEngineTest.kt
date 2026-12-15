package com.hypr.obsync.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObsyncConflictEngineTest {

    @Test
    fun moveAndEdit_nonOverlapping_autoResolvesToMovedPath() {
        val plan = ObsyncConflictEngine.analyzeAndResolve(
            ConflictInput(
                filePath = "Inbox/Daily.md",
                secondaryPath = "Archive/Daily.md",
                baseContent = "# Daily\n\n- A",
                currentContent = "# Daily\n\n- A\n- B from phone",
                incomingContent = "# Daily\n\n- A",
                isRenamedOnRemote = true,
            ),
        )
        assertEquals(ConflictType.MOVE_EDIT, plan.conflictType)
        assertEquals(ConflictResolutionStatus.AUTO_RESOLVED, plan.status)
        assertEquals("Archive/Daily.md", plan.targetPath)
        assertTrue(plan.resolvedContent.contains("- B from phone"))
        assertFalse(plan.requiresUserAttention)
    }

    @Test
    fun moveAndEdit_overlapping_queuesForReview() {
        val plan = ObsyncConflictEngine.analyzeAndResolve(
            ConflictInput(
                filePath = "Inbox/Daily.md",
                secondaryPath = "Archive/Daily.md",
                baseContent = "# Daily\nTitle line",
                currentContent = "# Daily\nPhone title",
                incomingContent = "# Daily\nDesktop title",
                isRenamedOnRemote = true,
            ),
        )
        assertEquals(ConflictType.MOVE_EDIT, plan.conflictType)
        assertEquals(ConflictResolutionStatus.NEEDS_REVIEW, plan.status)
        assertTrue(plan.requiresUserAttention)
        assertEquals("Archive/Daily.md", plan.targetPath)
    }

    @Test
    fun deleteVsEdit_substantiveEdit_neverDeletesAndQueuesReview() {
        val plan = ObsyncConflictEngine.analyzeAndResolve(
            ConflictInput(
                filePath = "Projects/Plan.md",
                baseContent = "# Plan\n- Step 1",
                currentContent = "# Plan\n- Step 1\n- New insight on phone",
                incomingContent = "",
                isDeletedOnRemote = true,
            ),
        )
        assertEquals(ConflictType.DELETE_EDIT, plan.conflictType)
        assertEquals(ConflictResolutionStatus.NEEDS_REVIEW, plan.status)
        assertTrue(plan.resolvedContent.contains("New insight on phone"))
        assertTrue(plan.requiresUserAttention)
    }

    @Test
    fun deleteVsEdit_uneditedLocal_autoDeletesSafely() {
        val plan = ObsyncConflictEngine.analyzeAndResolve(
            ConflictInput(
                filePath = "Projects/Old.md",
                baseContent = "# Old\n- Done",
                currentContent = "# Old\n- Done",
                incomingContent = "",
                isDeletedOnRemote = true,
            ),
        )
        assertEquals(ConflictType.DELETE_EDIT, plan.conflictType)
        assertEquals(ConflictResolutionStatus.AUTO_RESOLVED, plan.status)
        assertEquals("", plan.resolvedContent)
    }

    @Test
    fun addAdd_identicalAfterCrlfNormalization_autoResolves() {
        val plan = ObsyncConflictEngine.analyzeAndResolve(
            ConflictInput(
                filePath = "Notes/New.md",
                baseContent = null,
                currentContent = "# New\nLine 1\nLine 2",
                incomingContent = "# New\r\nLine 1\r\nLine 2",
                isBothAdded = true,
            ),
        )
        assertEquals(ConflictType.ADD_ADD_IDENTICAL, plan.conflictType)
        assertEquals(ConflictResolutionStatus.AUTO_RESOLVED, plan.status)
        assertFalse(plan.requiresUserAttention)
    }

    @Test
    fun addAdd_divergent_preservesBothAndQueuesReview() {
        val plan = ObsyncConflictEngine.analyzeAndResolve(
            ConflictInput(
                filePath = "Notes/Sync.md",
                baseContent = null,
                currentContent = "# Phone copy",
                incomingContent = "# Desktop copy",
                isBothAdded = true,
            ),
        )
        assertEquals(ConflictType.ADD_ADD_DIVERGENT, plan.conflictType)
        assertEquals(ConflictResolutionStatus.NEEDS_REVIEW, plan.status)
        assertEquals("# Phone copy", plan.resolvedContent)
        assertEquals("# Desktop copy", plan.secondaryFileContent)
    }

    @Test
    fun modifyDisjoint_mergesCleanlyWithoutMarkers() {
        val plan = ObsyncConflictEngine.analyzeAndResolve(
            ConflictInput(
                filePath = "Atlas/Doc.md",
                baseContent = "# Doc\n\n## A\nbaseA\n\n## B\nbaseB",
                currentContent = "# Doc\n\n## A\nbaseA\n\n## B\nphoneB",
                incomingContent = "# Doc\n\n## A\ndesktopA\n\n## B\nbaseB",
            ),
        )
        assertEquals(ConflictType.MODIFY_DISJOINT, plan.conflictType)
        assertEquals(ConflictResolutionStatus.AUTO_RESOLVED, plan.status)
        assertTrue(plan.resolvedContent.contains("desktopA"))
        assertTrue(plan.resolvedContent.contains("phoneB"))
        assertFalse(plan.resolvedContent.contains("<<<<<<<"))
    }

    @Test
    fun modifyOverlap_queuesHunksAndAppliesManualSelection() {
        val plan = ObsyncConflictEngine.analyzeAndResolve(
            ConflictInput(
                filePath = "Notes/Copy.md",
                baseContent = "Header\nOld line\nFooter",
                currentContent = "Header\nPhone line\nFooter",
                incomingContent = "Header\nDesktop line\nFooter",
            ),
        )
        assertEquals(ConflictType.MODIFY_OVERLAP, plan.conflictType)
        assertEquals(ConflictResolutionStatus.NEEDS_REVIEW, plan.status)
        val conflictHunk = plan.hunks.first { it.type == ConflictHunkType.CONFLICT }
        val mergedDesktop = ObsyncConflictEngine.applyManualResolution(
            currentContent = "Header\nPhone line\nFooter",
            incomingContent = "Header\nDesktop line\nFooter",
            action = ManualResolutionAction.APPLY_HUNKS,
            hunks = plan.hunks,
            hunkChoices = mapOf(conflictHunk.id to HunkChoice.DESKTOP),
        )
        assertEquals("Header\nDesktop line\nFooter", mergedDesktop)
    }

    @Test
    fun crlfOnlyNoise_autoResolvesToLf() {
        val plan = ObsyncConflictEngine.analyzeAndResolve(
            ConflictInput(
                filePath = "Notes/List.md",
                baseContent = "a\nb",
                currentContent = "a\nb",
                incomingContent = "a\r\nb\r\n",
            ),
        )
        assertEquals(ConflictType.FORMAT_NOISE, plan.conflictType)
        assertEquals(ConflictResolutionStatus.AUTO_RESOLVED, plan.status)
        assertFalse(plan.resolvedContent.contains("\r\n"))
    }

    @Test
    fun binaryConflict_neverTextMerges() {
        val plan = ObsyncConflictEngine.analyzeAndResolve(
            ConflictInput(
                filePath = "Attachments/diagram.png",
                currentContent = "phone-bytes",
                incomingContent = "desktop-bytes",
                isBinary = true,
            ),
        )
        assertEquals(ConflictType.BINARY_CONFLICT, plan.conflictType)
        assertEquals(ConflictResolutionStatus.NEEDS_REVIEW, plan.status)
        assertTrue(plan.secondaryFilePath.contains(".sync-conflict-desktop"))
    }

    @Test
    fun caseCollision_isolatesPaths() {
        val plan = ObsyncConflictEngine.analyzeAndResolve(
            ConflictInput(
                filePath = "Projects/note.md",
                secondaryPath = "Projects/Note.md",
                currentContent = "phone",
                incomingContent = "desktop",
                hasCaseCollision = true,
            ),
        )
        assertEquals(ConflictType.CASE_OR_TYPE_COLLISION, plan.conflictType)
        assertEquals(ConflictResolutionStatus.NEEDS_REVIEW, plan.status)
    }

    @Test
    fun parseRawConflictMarkers_extractsHunksCleanly() {
        val raw = "Intro\n<<<<<<< HEAD\nPhone edit\n=======\nDesktop edit\n>>>>>>> main\nOutro"
        assertTrue(ObsyncConflictEngine.hasRawConflictMarkers(raw))
        val (hunks, found) = ObsyncConflictEngine.parseRawConflictMarkers(raw)
        assertTrue(found)
        val conflict = hunks.single { it.type == ConflictHunkType.CONFLICT }
        assertEquals(listOf("Phone edit"), conflict.localLines)
        assertEquals(listOf("Desktop edit"), conflict.incomingLines)
    }
}
