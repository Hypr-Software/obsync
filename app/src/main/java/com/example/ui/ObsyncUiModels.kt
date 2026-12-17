package com.example.ui

import androidx.compose.runtime.Immutable
import com.example.BuildConfig
import com.example.data.github.GitHubRepoDto
import com.example.data.local.SyncLogEntity
import com.example.data.local.SyncTrigger
import com.example.data.local.VaultEntity
import com.example.data.local.VaultSyncStatus
import com.example.data.prefs.ObsyncSettings
import com.example.git.ConflictEntry
import com.example.git.GitBinaryDiagnostic
import com.example.git.StoragePathResolver
import com.example.git.SyncPhase
import com.example.ui.components.AsciiStreamMode
import java.io.File

@Immutable
data class FirebaseGitHubAuthUiState(
    val isAuthenticating: Boolean = false,
    val isReauthenticating: Boolean = false,
    val isLinkingAccount: Boolean = false,
    val collisionEmail: String = "",
    val collisionMessage: String = "",
    val hasSignedInFirebaseUser: Boolean = false,
    val errorMessage: String = "",
    val isUnavailable: Boolean = false,
    val noticeMessage: String = "",
) {
    val hasCollision: Boolean get() = collisionMessage.isNotBlank()
    val isBusy: Boolean get() = isAuthenticating || isReauthenticating || isLinkingAccount
}

@Immutable
data class GitHubInstallationUiState(
    val needsGitHubInstallation: Boolean = false,
    val isOAuthAppMisconfigured: Boolean = false,
    val appSlug: String = "",
    val manageUrl: String = "",
    val repositorySelection: String = "",
    val contentsPermission: String = "",
)

sealed class RepoValidationState {
    data object Idle : RepoValidationState()
    data class Validating(val repoId: Long) : RepoValidationState()
    data class Valid(
        val repo: GitHubRepoDto,
        val canPush: Boolean,
        val isEmptyRepo: Boolean,
    ) : RepoValidationState()
    data class Invalid(val repo: GitHubRepoDto, val message: String) : RepoValidationState()
}

@Immutable
data class CloneDraftState(
    val isSheetVisible: Boolean = false,
    val selectedRepo: GitHubRepoDto? = null,
    val selectedTreeUri: String = "",
    val selectedFolderPath: String = "",
    val cloneIntoSubfolder: Boolean = true,
    val isCloning: Boolean = false,
    val cloneSucceeded: Boolean = false,
    val cloneProgressText: String = "",
    val cloneProgressFraction: Float? = null,
    val errorMessage: String = "",
) {
    val effectiveTargetPath: String
        get() {
            if (selectedFolderPath.isBlank()) return ""
            val repo = selectedRepo ?: return selectedFolderPath
            val base = File(selectedFolderPath)
            val isPlainProtected = StoragePathResolver.isProtectedPlainFolder(base.absolutePath)
            val alreadyNamed = base.name.equals(repo.name, ignoreCase = true)
            return if (cloneIntoSubfolder && (!alreadyNamed || isPlainProtected)) {
                File(base, repo.name).absolutePath
            } else {
                base.absolutePath
            }
        }
}

@Immutable
data class SystemStatusState(
    val hasCheckedSystem: Boolean = false,
    val hasAllFilesAccess: Boolean = false,
    val isAccessibilityEnabled: Boolean = false,
    val isBatteryOptimizationIgnored: Boolean = false,
    val gitDiagnostic: GitBinaryDiagnostic = GitBinaryDiagnostic(
        isAvailable = false,
        binaryPath = "",
        versionOutput = "",
        isCustomBinary = false,
    ),
    val cloneExistsOnDisk: Boolean = false,
) {
    val allRequiredPermissionsGranted: Boolean
        get() = hasAllFilesAccess && isAccessibilityEnabled && isBatteryOptimizationIgnored
}

enum class OnboardingStep(val index: Int) {
    WELCOME(0),
    CONNECT_GITHUB(1),
    SELECT_REPO(2),
    PERMISSIONS(3),
    LOCATION_AND_CLONE(4),
}

@Immutable
data class OnboardingUiState(
    val isHydrated: Boolean = false,
    val isActive: Boolean = false,
    val currentStep: OnboardingStep = OnboardingStep.WELCOME,
)

@Immutable
data class VaultMaintenanceUiState(
    val conflicts: List<ConflictEntry> = emptyList(),
    val isConflictSheetVisible: Boolean = false,
    val resolvingConflictPath: String? = null,
    val localOutgoingCount: Int = 0,
    val remoteIncomingCount: Int = 0,
    val gitignorePatterns: List<String> = emptyList(),
    val isUpdatingGitignore: Boolean = false,
)

@Immutable
data class ObsyncUiState(
    val settings: ObsyncSettings = ObsyncSettings(),
    val activeVault: VaultEntity? = null,
    val syncLogs: List<SyncLogEntity> = emptyList(),
    val systemStatus: SystemStatusState = SystemStatusState(),
    val repositories: List<GitHubRepoDto> = emptyList(),
    val isLoadingRepos: Boolean = false,
    val repoErrorMessage: String = "",
    val repoSearchQuery: String = "",
    val githubAuth: FirebaseGitHubAuthUiState = FirebaseGitHubAuthUiState(),
    val installationState: GitHubInstallationUiState = GitHubInstallationUiState(),
    val repoValidation: RepoValidationState = RepoValidationState.Idle,
    val isValidatingPat: Boolean = false,
    val patErrorMessage: String = "",
    val cloneDraft: CloneDraftState = CloneDraftState(),
    val isSyncingNow: Boolean = false,
    val activeSyncTrigger: SyncTrigger? = null,
    val activeSyncPhase: SyncPhase? = null,
    val isGitHubAuthValid: Boolean = true,
    val isCheckingRemote: Boolean = false,
    val maintenance: VaultMaintenanceUiState = VaultMaintenanceUiState(),
    val onboarding: OnboardingUiState = OnboardingUiState(),
    val permissionsErrorMessage: String = "",
    val permissionWarningMessage: String = "",
) {
    val effectiveGitHubAppSlug: String
        get() = installationState.appSlug
            .ifBlank { settings.githubAppSlug }
            .ifBlank { BuildConfig.GITHUB_APP_SLUG }

    val githubRepoSelectionUrl: String
        get() = when {
            effectiveGitHubAppSlug.isNotBlank() ->
                "https://github.com/apps/$effectiveGitHubAppSlug/installations/new"

            installationState.manageUrl.isNotBlank() ->
                installationState.manageUrl

            settings.installationManageUrl.isNotBlank() ->
                settings.installationManageUrl

            else ->
                "https://github.com/settings/installations"
        }

    val isCloneMissing: Boolean
        get() = activeVault == null || !systemStatus.cloneExistsOnDisk

    val isGitHubAuthorizationLost: Boolean
        get() = !settings.isSignedIn || !isGitHubAuthValid

    val showGitHubAuthRenewalCard: Boolean
        get() = isGitHubAuthorizationLost

    val showGitBinaryErrorBanner: Boolean
        get() = systemStatus.hasCheckedSystem && !systemStatus.gitDiagnostic.isAvailable

    val showRepoSetupCard: Boolean
        get() = !isGitHubAuthorizationLost && (isCloneMissing || !systemStatus.hasAllFilesAccess)

    val showPermissionsCard: Boolean
        get() = !systemStatus.allRequiredPermissionsGranted

    val isSetupComplete: Boolean
        get() = !showGitHubAuthRenewalCard && !showRepoSetupCard && !showPermissionsCard

    val isMasterActive: Boolean
        get() = isSetupComplete && settings.masterEnabled

    val streamMode: AsciiStreamMode
        get() = when {
            cloneDraft.isCloning -> AsciiStreamMode.ACTIVE_PULL
            !isMasterActive -> AsciiStreamMode.STOP
            activeSyncPhase == SyncPhase.CHECKING -> AsciiStreamMode.ACTIVE_PULL
            activeSyncPhase == SyncPhase.PULL -> AsciiStreamMode.ACTIVE_PULL
            activeSyncPhase == SyncPhase.PUSH -> AsciiStreamMode.ACTIVE_PUSH
            isCloneMissing -> AsciiStreamMode.UNCLONED
            activeVault?.statusEnum == VaultSyncStatus.ERROR -> AsciiStreamMode.STOP
            else -> AsciiStreamMode.IDLE
        }
}
