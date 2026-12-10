package com.hypr.obsync.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.hypr.obsync.AppContainer
import com.hypr.obsync.ObsyncApplication
import com.hypr.obsync.data.local.ConflictSnapshotEntity
import com.hypr.obsync.data.prefs.ObsyncSettings
import com.hypr.obsync.data.prefs.ThemeMode
import com.hypr.obsync.engine.ConflictInput
import com.hypr.obsync.engine.ConflictResolutionStatus
import com.hypr.obsync.engine.ConflictSource
import com.hypr.obsync.engine.HunkChoice
import com.hypr.obsync.engine.LocalFolderScanSummary
import com.hypr.obsync.engine.ManualResolutionAction
import com.hypr.obsync.engine.MergeHunk
import com.hypr.obsync.engine.ObsyncConflictEngine
import com.hypr.obsync.engine.RepoGitConfigState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class SnapshotFilter {
    ALL,
    AUTO,
    REVIEWED,
    UNDONE,
}

@Immutable
data class ObsyncEngineUiState(
    val allSnapshots: List<ConflictSnapshotEntity> = emptyList(),
    val pendingReview: List<ConflictSnapshotEntity> = emptyList(),
    val snapshotFilter: SnapshotFilter = SnapshotFilter.ALL,
    val isScanningFolder: Boolean = false,
    val lastScanSummary: LocalFolderScanSummary? = null,
    val scanError: String = "",
    val gitConfig: RepoGitConfigState = RepoGitConfigState(),
    val isApplyingGitConfig: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val preferRebase: Boolean = true,
    val autoNormalizeLineEndings: Boolean = true,
    val isWindowsGuide: Boolean = false,
    val statusMessage: String = "",
    val hunkSelections: Map<Long, Map<Int, HunkChoice>> = emptyMap(),
) {
    val autoResolvedCount: Int
        get() = allSnapshots.count { it.statusEnum == ConflictResolutionStatus.AUTO_RESOLVED }

    val pendingReviewCount: Int
        get() = pendingReview.size

    val totalSnapshotsCount: Int
        get() = allSnapshots.size

    val filteredSnapshots: List<ConflictSnapshotEntity>
        get() = when (snapshotFilter) {
            SnapshotFilter.ALL -> allSnapshots
            SnapshotFilter.AUTO -> allSnapshots.filter {
                it.statusEnum == ConflictResolutionStatus.AUTO_RESOLVED
            }
            SnapshotFilter.REVIEWED -> allSnapshots.filter {
                it.statusEnum == ConflictResolutionStatus.MANUALLY_RESOLVED
            }
            SnapshotFilter.UNDONE -> allSnapshots.filter {
                it.statusEnum == ConflictResolutionStatus.UNDONE
            }
        }
}

class ObsyncEngineViewModel(
    application: Application,
    private val container: AppContainer,
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application,
        (application as ObsyncApplication).container,
    )

    private val snapshotFilterFlow = MutableStateFlow(SnapshotFilter.ALL)
    private val scanStateFlow = MutableStateFlow(ScanState())
    private val gitConfigFlow = MutableStateFlow(RepoGitConfigState())
    private val isApplyingConfigFlow = MutableStateFlow(false)
    private val isWindowsGuideFlow = MutableStateFlow(false)
    private val statusMessageFlow = MutableStateFlow("")
    private val hunkSelectionsFlow = MutableStateFlow<Map<Long, Map<Int, HunkChoice>>>(emptyMap())

    private data class ScanState(
        val isScanning: Boolean = false,
        val summary: LocalFolderScanSummary? = null,
        val error: String = "",
    )

    val uiState: StateFlow<ObsyncEngineUiState> = combine(
        container.conflictSnapshotRepository.allSnapshots,
        container.conflictSnapshotRepository.pendingReview,
        container.preferences.settingsFlow,
        snapshotFilterFlow,
        scanStateFlow,
        gitConfigFlow,
        isApplyingConfigFlow,
        isWindowsGuideFlow,
        statusMessageFlow,
        hunkSelectionsFlow,
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val all = arr[0] as List<ConflictSnapshotEntity>
        @Suppress("UNCHECKED_CAST")
        val pending = arr[1] as List<ConflictSnapshotEntity>
        val settings = arr[2] as ObsyncSettings
        val filter = arr[3] as SnapshotFilter
        val scan = arr[4] as ScanState
        val gitCfg = arr[5] as RepoGitConfigState
        val applyingCfg = arr[6] as Boolean
        val isWin = arr[7] as Boolean
        val statusMsg = arr[8] as String
        @Suppress("UNCHECKED_CAST")
        val hunkSel = arr[9] as Map<Long, Map<Int, HunkChoice>>

        ObsyncEngineUiState(
            allSnapshots = all,
            pendingReview = pending,
            snapshotFilter = filter,
            isScanningFolder = scan.isScanning,
            lastScanSummary = scan.summary,
            scanError = scan.error,
            gitConfig = gitCfg,
            isApplyingGitConfig = applyingCfg,
            themeMode = settings.themeMode,
            preferRebase = settings.preferRebase,
            autoNormalizeLineEndings = settings.autoNormalizeLineEndings,
            isWindowsGuide = isWin,
            statusMessage = statusMsg,
            hunkSelections = hunkSel,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = ObsyncEngineUiState(),
    )

    init {
        refreshRepoGitConfig()
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            container.preferences.setThemeMode(mode)
        }
    }

    fun setPreferRebase(enabled: Boolean) {
        viewModelScope.launch {
            container.preferences.setPreferRebase(enabled)
        }
    }

    fun setAutoNormalizeLineEndings(enabled: Boolean) {
        viewModelScope.launch {
            container.preferences.setAutoNormalizeLineEndings(enabled)
        }
    }

    fun setSnapshotFilter(filter: SnapshotFilter) {
        snapshotFilterFlow.value = filter
    }

    fun setWindowsGuide(isWindows: Boolean) {
        isWindowsGuideFlow.value = isWindows
    }

    fun clearStatusMessage() {
        statusMessageFlow.value = ""
    }

    fun selectHunkChoice(snapshotId: Long, hunkId: Int, choice: HunkChoice) {
        hunkSelectionsFlow.update { current ->
            val map = current[snapshotId].orEmpty().toMutableMap()
            map[hunkId] = choice
            current + (snapshotId to map)
        }
    }

    fun computeHunks(snapshot: ConflictSnapshotEntity): List<MergeHunk> {
        if (snapshot.isBinary) return emptyList()
        if (ObsyncConflictEngine.hasRawConflictMarkers(snapshot.resolvedContent)) {
            val (parsed, found) = ObsyncConflictEngine.parseRawConflictMarkers(snapshot.resolvedContent)
            if (found) return parsed
        }
        val plan = ObsyncConflictEngine.analyzeAndResolve(
            ConflictInput(
                filePath = snapshot.filePath,
                secondaryPath = snapshot.secondaryPath,
                baseContent = snapshot.baseContent.takeIf { it.isNotEmpty() },
                currentContent = snapshot.currentContent,
                incomingContent = snapshot.incomingContent,
                isBinary = snapshot.isBinary,
            ),
        )
        return plan.hunks
    }

    fun resolveSnapshot(
        snapshot: ConflictSnapshotEntity,
        action: ManualResolutionAction,
    ) {
        viewModelScope.launch {
            val hunks = computeHunks(snapshot)
            val choices = hunkSelectionsFlow.value[snapshot.id].orEmpty()
            val resolvedText = ObsyncConflictEngine.applyManualResolution(
                currentContent = snapshot.currentContent,
                incomingContent = snapshot.incomingContent,
                action = action,
                hunks = hunks,
                hunkChoices = choices,
            )

            val writeOk = writeSnapshotContent(snapshot, resolvedText)
            val strategy = when (action) {
                ManualResolutionAction.KEEP_PHONE -> "Kept Phone"
                ManualResolutionAction.KEEP_DESKTOP -> "Kept Desktop"
                ManualResolutionAction.KEEP_BOTH -> "Kept Both (Divider)"
                ManualResolutionAction.APPLY_HUNKS -> "Merged Hunks"
            }
            val summary = if (writeOk) {
                "Resolved via $strategy · Original snapshot preserved for Undo."
            } else {
                "Recorded $strategy in log (file could not be overwritten on disk)."
            }

            container.conflictSnapshotRepository.markResolved(
                id = snapshot.id,
                strategyLabel = strategy,
                summary = summary,
                resolvedContent = resolvedText,
            )
            hunkSelectionsFlow.update { it - snapshot.id }
            statusMessageFlow.value = "${snapshot.filePath} · $strategy"
        }
    }

    fun undoSnapshot(snapshot: ConflictSnapshotEntity) {
        viewModelScope.launch {
            if (!snapshot.canUndo) return@launch
            val restored = writeSnapshotContent(snapshot, snapshot.currentContent)
            val note = if (restored) {
                "Restored original phone snapshot for ${snapshot.filePath}."
            } else {
                "Marked undone in snapshot log (file path unavailable on disk)."
            }
            container.conflictSnapshotRepository.markUndone(
                id = snapshot.id,
                status = ConflictResolutionStatus.UNDONE.name,
                summary = note,
            )
            statusMessageFlow.value = note
        }
    }

    /**
     * Single guarded writer shared by resolve and undo flows for both local vault files
     * and SAF document URIs.
     */
    private suspend fun writeSnapshotContent(
        snapshot: ConflictSnapshotEntity,
        content: String,
    ): Boolean = when (snapshot.sourceEnum) {
        ConflictSource.VAULT -> withContext(Dispatchers.IO) {
            if (snapshot.vaultRootPath.isBlank() || snapshot.filePath.isBlank()) {
                return@withContext true
            }
            runCatching {
                val root = File(snapshot.vaultRootPath).canonicalFile
                val target = File(root, snapshot.filePath).canonicalFile
                // Prevent path traversal escaping the vault root.
                if (!target.path.startsWith(root.path + File.separator)) {
                    return@runCatching false
                }
                target.parentFile?.mkdirs()
                target.writeText(content)
                true
            }.getOrDefault(false)
        }

        ConflictSource.LOCAL_FOLDER -> {
            if (snapshot.documentUri.isBlank()) {
                true
            } else {
                runCatching {
                    container.localFolderScanner.writeDocumentText(
                        Uri.parse(snapshot.documentUri),
                        content,
                    )
                }.getOrDefault(false)
            }
        }
    }

    fun scanLocalFolder(treeUri: Uri?) {
        if (treeUri == null) return
        viewModelScope.launch {
            scanStateFlow.value = ScanState(isScanning = true)
            val autoNorm = container.preferences.settingsFlow.first().autoNormalizeLineEndings
            val result = container.localFolderScanner.scanTree(
                treeUri = treeUri,
                autoNormalizeCrlf = autoNorm,
            )
            result.onSuccess { summary ->
                scanStateFlow.value = ScanState(isScanning = false, summary = summary)
                statusMessageFlow.value = summary.message
            }.onFailure { err ->
                val msg = err.localizedMessage ?: "Failed scanning selected folder."
                scanStateFlow.value = ScanState(isScanning = false, error = msg)
                statusMessageFlow.value = msg
            }
        }
    }

    fun refreshRepoGitConfig() {
        viewModelScope.launch {
            val vault = container.dao.getActiveVault()
            if (vault == null) {
                gitConfigFlow.value = RepoGitConfigState(hasActiveVault = false, isLoaded = true)
                return@launch
            }
            val customPath = container.preferences.settingsFlow.first().customGitBinaryPath
            val state = withContext(Dispatchers.IO) {
                container.gitEngine.readRepoGitConfig(File(vault.localPath), customPath)
            }
            gitConfigFlow.value = state
        }
    }

    fun applyHardenedGitConfig() {
        viewModelScope.launch {
            val vault = container.dao.getActiveVault()
            if (vault == null) {
                statusMessageFlow.value = "Connect a vault first to apply .git/config directly."
                return@launch
            }
            isApplyingConfigFlow.value = true
            val customPath = container.preferences.settingsFlow.first().customGitBinaryPath
            val updated = withContext(Dispatchers.IO) {
                container.gitEngine.applyHardenedGitConfig(File(vault.localPath), customPath)
            }
            gitConfigFlow.value = updated
            isApplyingConfigFlow.value = false
            statusMessageFlow.value = "Applied pull.rebase=true, autoStash=true, autocrlf=input."
        }
    }

    fun clearSnapshots() {
        viewModelScope.launch {
            container.conflictSnapshotRepository.clearAll()
            statusMessageFlow.value = "Cleared safety snapshot log."
        }
    }

    companion object {
        fun factory(application: Application): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    ObsyncEngineViewModel(application) as T
            }
    }
}
