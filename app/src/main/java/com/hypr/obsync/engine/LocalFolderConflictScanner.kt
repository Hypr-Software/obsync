package com.hypr.obsync.engine

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.hypr.obsync.data.local.ConflictSnapshotEntity
import com.hypr.obsync.data.local.ConflictSnapshotRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LocalFolderScanSummary(
    val folderLabel: String = "",
    val scannedFiles: Int = 0,
    val crlfFilesFound: Int = 0,
    val markerConflictsFound: Int = 0,
    val conflictCopiesFound: Int = 0,
    val normalizedCount: Int = 0,
    val queuedCount: Int = 0,
    val message: String = "",
)

/**
 * Zero-permission Storage Access Framework (`OpenDocumentTree`) scanner.
 * Inspects local folders for:
 *  - `.sync-conflict-*` copies
 *  - raw Git `<<<<<<<` / `=======` / `>>>>>>>` conflict markers
 *  - CRLF line-ending drift (with optional snapshot-backed auto-normalization)
 */
class LocalFolderConflictScanner(
    private val context: Context,
    private val snapshotRepository: ConflictSnapshotRepository,
) {
    private val resolver = context.contentResolver

    suspend fun scanTree(
        treeUri: Uri,
        autoNormalizeCrlf: Boolean = true,
        maxFiles: Int = 250,
    ): Result<LocalFolderScanSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val folderLabel = rootDocId.substringAfter(':').ifBlank { rootDocId }
            val stack = ArrayDeque<Pair<String, String>>()
            stack.add(rootDocId to "")

            var scanned = 0
            var crlfFound = 0
            var markerConflicts = 0
            var conflictCopies = 0
            var normalized = 0
            var queued = 0

            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )

            while (stack.isNotEmpty() && scanned < maxFiles) {
                val (parentId, prefix) = stack.removeFirst()
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
                resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)

                    while (cursor.moveToNext() && scanned < maxFiles) {
                        val docId = cursor.getString(idIdx) ?: continue
                        val name = cursor.getString(nameIdx) ?: continue
                        val mime = cursor.getString(mimeIdx).orEmpty()

                        if (name == ".git" || name == ".obsidian" || name == ".trash") continue

                        val relPath = if (prefix.isEmpty()) name else "$prefix/$name"
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            stack.add(docId to relPath)
                            continue
                        }

                        if (!isScannableTextFile(name, mime)) continue
                        scanned++
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        val rawContent = runCatching {
                            resolver.openInputStream(docUri)?.bufferedReader()?.use { it.readText() }
                        }.getOrNull() ?: continue

                        // 1. Existing `.sync-conflict-*` copy
                        if (ConflictFileUtils.isConflictCopyName(name)) {
                            conflictCopies++
                            queued++
                            snapshotRepository.recordSnapshot(
                                ConflictSnapshotEntity(
                                    source = ConflictSource.LOCAL_FOLDER.name,
                                    filePath = relPath,
                                    documentUri = docUri.toString(),
                                    conflictType = ConflictType.ADD_ADD_DIVERGENT.name,
                                    status = ConflictResolutionStatus.NEEDS_REVIEW.name,
                                    strategyLabel = "Conflict Copy Found",
                                    summary = "Detected existing sync conflict copy in local folder.",
                                    currentContent = rawContent,
                                    incomingContent = rawContent,
                                    resolvedContent = rawContent,
                                ),
                            )
                            continue
                        }

                        // 2. Raw Git conflict markers (`<<<<<<<` / `=======` / `>>>>>>>`)
                        if (ObsyncConflictEngine.hasRawConflictMarkers(rawContent)) {
                            markerConflicts++
                            queued++
                            val (hunks, _) = ObsyncConflictEngine.parseRawConflictMarkers(rawContent)
                            val phoneText = hunks.joinToString("\n") { hunk ->
                                hunk.localLines.joinToString("\n")
                            }
                            val desktopText = hunks.joinToString("\n") { hunk ->
                                hunk.incomingLines.joinToString("\n")
                            }
                            snapshotRepository.recordSnapshot(
                                ConflictSnapshotEntity(
                                    source = ConflictSource.LOCAL_FOLDER.name,
                                    filePath = relPath,
                                    documentUri = docUri.toString(),
                                    conflictType = ConflictType.MODIFY_OVERLAP.name,
                                    status = ConflictResolutionStatus.NEEDS_REVIEW.name,
                                    strategyLabel = "Raw Git Markers",
                                    summary = "Found raw conflict markers inside note — queued for clean hunk resolution.",
                                    currentContent = phoneText,
                                    incomingContent = desktopText,
                                    resolvedContent = rawContent,
                                ),
                            )
                            continue
                        }

                        // 3. CRLF line-ending drift
                        val eol = ObsyncConflictEngine.detectLineEndingStyle(rawContent)
                        if (eol == LineEndingStyle.CRLF || eol == LineEndingStyle.MIXED) {
                            crlfFound++
                            if (autoNormalizeCrlf) {
                                val normalizedText = ObsyncConflictEngine.normalizeLineEndings(rawContent)
                                val wrote = writeDocumentText(docUri, normalizedText)
                                if (wrote) {
                                    normalized++
                                    snapshotRepository.recordSnapshot(
                                        ConflictSnapshotEntity(
                                            source = ConflictSource.LOCAL_FOLDER.name,
                                            filePath = relPath,
                                            documentUri = docUri.toString(),
                                            conflictType = ConflictType.FORMAT_NOISE.name,
                                            status = ConflictResolutionStatus.AUTO_RESOLVED.name,
                                            strategyLabel = "CRLF Normalized",
                                            summary = "Converted ${eol.name} line endings to LF to prevent cross-OS conflicts.",
                                            baseContent = rawContent,
                                            currentContent = rawContent,
                                            incomingContent = normalizedText,
                                            resolvedContent = normalizedText,
                                            resolvedAtMs = System.currentTimeMillis(),
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val summaryMsg = when {
                queued == 0 && normalized == 0 && crlfFound == 0 ->
                    "Clean! Scanned $scanned file(s) with zero conflicts."

                else ->
                    "Scanned $scanned file(s): $normalized CRLF fixed, $queued queued for review."
            }

            LocalFolderScanSummary(
                folderLabel = folderLabel,
                scannedFiles = scanned,
                crlfFilesFound = crlfFound,
                markerConflictsFound = markerConflicts,
                conflictCopiesFound = conflictCopies,
                normalizedCount = normalized,
                queuedCount = queued,
                message = summaryMsg,
            )
        }
    }

    suspend fun writeDocumentText(docUri: Uri, content: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            resolver.openOutputStream(docUri, "wt")?.bufferedWriter()?.use { writer ->
                writer.write(content)
            } != null
        }.getOrDefault(false)
    }

    private fun isScannableTextFile(name: String, mime: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".md") ||
            lower.endsWith(".txt") ||
            lower.endsWith(".markdown") ||
            lower.endsWith(".canvas") ||
            lower.endsWith(".json") ||
            mime.startsWith("text/")
    }
}
