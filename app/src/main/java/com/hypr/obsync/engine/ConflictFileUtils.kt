package com.hypr.obsync.engine

/**
 * Single source of truth for `.sync-conflict-*` naming, detection, and parsing
 * across native Git merges, vault maintenance scans, and SAF folder scans.
 */
object ConflictFileUtils {
    const val CONFLICT_MARKER = ".sync-conflict-"
    private val CONFLICT_FILE_REGEX = Regex("""^(.*)\.sync-conflict-([^./\\]+)(\.[^./\\]+)?$""")

    fun isConflictCopyName(name: String): Boolean = name.contains(CONFLICT_MARKER)

    fun buildConflictCopyPath(originalRelPath: String, suffix: String): String {
        val slashIdx = originalRelPath.lastIndexOf('/')
        val parent = if (slashIdx >= 0) originalRelPath.substring(0, slashIdx) else ""
        val name = if (slashIdx >= 0) originalRelPath.substring(slashIdx + 1) else originalRelPath
        val dotIdx = name.lastIndexOf('.')
        val copyName = if (dotIdx > 0) {
            "${name.substring(0, dotIdx)}$CONFLICT_MARKER$suffix.${name.substring(dotIdx + 1)}"
        } else {
            "$name$CONFLICT_MARKER$suffix"
        }
        return if (parent.isEmpty()) copyName else "$parent/$copyName"
    }

    /** Returns `primaryRelPath to stamp` when [relPath] is a valid conflict copy path, else null. */
    fun parseConflictRelPath(relPath: String): Pair<String, String>? {
        val match = CONFLICT_FILE_REGEX.matchEntire(relPath) ?: return null
        val prefix = match.groupValues[1]
        val stamp = match.groupValues[2]
        val ext = match.groupValues[3]
        return "$prefix$ext" to stamp
    }
}
