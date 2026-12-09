package com.hypr.obsync.engine

enum class ConflictType(
    val badgeLabel: String,
    val isSafeAutoDefault: Boolean,
) {
    MOVE_EDIT("MOVE + EDIT", true),
    DELETE_EDIT("DELETE vs EDIT", false),
    ADD_ADD_IDENTICAL("ADD / ADD", true),
    ADD_ADD_DIVERGENT("ADD / ADD", false),
    MODIFY_DISJOINT("3-WAY MERGE", true),
    MODIFY_OVERLAP("OVERLAP", false),
    FORMAT_NOISE("CRLF / SPACE", true),
    CASE_OR_TYPE_COLLISION("PATH COLLISION", false),
    BINARY_CONFLICT("BINARY", false),
    INTERRUPTED_STATE("REPO STATE", true),
}

enum class ConflictResolutionStatus {
    AUTO_RESOLVED,
    NEEDS_REVIEW,
    MANUALLY_RESOLVED,
    UNDONE,
}

enum class ConflictSource {
    VAULT,
    LOCAL_FOLDER,
}

enum class ConflictHunkType {
    COMMON,
    AUTO_LOCAL,
    AUTO_INCOMING,
    CONFLICT,
}

enum class HunkChoice {
    PHONE,
    DESKTOP,
    BOTH_PHONE_FIRST,
    BOTH_DESKTOP_FIRST,
}

enum class LineEndingStyle {
    LF,
    CRLF,
    MIXED,
    NONE,
}

data class MergeHunk(
    val id: Int,
    val type: ConflictHunkType,
    val baseLines: List<String>,
    val localLines: List<String>,
    val incomingLines: List<String>,
    val selectedChoice: HunkChoice = HunkChoice.PHONE,
)

data class ConflictInput(
    val filePath: String,
    val secondaryPath: String = "",
    val baseContent: String? = null,
    val currentContent: String? = null,
    val incomingContent: String? = null,
    val isDeletedOnRemote: Boolean = false,
    val isDeletedLocally: Boolean = false,
    val isRenamedOnRemote: Boolean = false,
    val isBothAdded: Boolean = false,
    val isBinary: Boolean = false,
    val hasCaseCollision: Boolean = false,
    val hasTypeCollision: Boolean = false,
    val hasInterruptedOp: Boolean = false,
    val autoNormalizeLineEndings: Boolean = true,
)

data class ConflictResolutionPlan(
    val conflictType: ConflictType,
    val status: ConflictResolutionStatus,
    val strategyLabel: String,
    val summary: String,
    val resolvedContent: String,
    val targetPath: String,
    val secondaryFilePath: String = "",
    val secondaryFileContent: String? = null,
    val hunks: List<MergeHunk> = emptyList(),
    val requiresUserAttention: Boolean = false,
    val warnings: List<String> = emptyList(),
    val autoMergedHunkCount: Int = 0,
    val conflictHunkCount: Int = 0,
)

enum class ManualResolutionAction {
    KEEP_PHONE,
    KEEP_DESKTOP,
    KEEP_BOTH,
    APPLY_HUNKS,
}

data class GitHygieneCommand(
    val id: String,
    val title: String,
    val command: String,
    val rationale: String,
    val phaseTag: String,
)

data class RepoGitConfigState(
    val pullRebase: String = "",
    val rebaseAutoStash: String = "",
    val coreAutocrlf: String = "",
    val coreFileMode: String = "",
    val hasActiveVault: Boolean = false,
    val isLoaded: Boolean = false,
) {
    val isFullyHardened: Boolean
        get() = pullRebase == "true" &&
            rebaseAutoStash == "true" &&
            coreAutocrlf == "input" &&
            coreFileMode == "false"
}
