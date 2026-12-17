package com.example.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.data.github.GitHubRepoDto
import com.example.data.local.VaultEntity
import com.example.data.prefs.AuthMethod
import com.example.data.prefs.ObsyncSettings
import com.example.git.ConflictEntry
import com.example.git.ConflictResolutionChoice
import com.example.git.GitBinaryDiagnostic
import com.example.ui.screens.ObsyncHeroScreen
import com.example.ui.theme.ObsyncTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ObsyncHeroScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun setHero(
        uiState: ObsyncUiState,
        onToggleMaster: (Boolean) -> Unit = {},
    ) {
        composeRule.setContent {
            HeroUnderTest(uiState = uiState, onToggleMaster = onToggleMaster)
        }
    }

    @Test
    fun `renders title and renewal card when signed out`() {
        setHero(ObsyncUiState())

        composeRule.onNodeWithTag("hero_app_title").assertExists().assertTextEquals("Obsync")
        composeRule.onNodeWithTag("card_github_auth_renewal").assertExists()
        composeRule.onNodeWithTag("card_permissions_setup").assertExists()
    }

    @Test
    fun `master toggle is off and turns on when setup is complete`() {
        var toggled: Boolean? = null
        setHero(readyState(masterEnabled = false), onToggleMaster = { toggled = it })

        composeRule.onNodeWithTag("master_toggle_button").assertTextEquals("OFF").performClick()

        assertEquals(true, toggled)
    }

    @Test
    fun `master toggle is on and turns off when setup is complete`() {
        var toggled: Boolean? = null
        setHero(readyState(masterEnabled = true), onToggleMaster = { toggled = it })

        composeRule.onNodeWithTag("master_toggle_button").assertTextEquals("ON").performClick()

        assertEquals(false, toggled)
    }

    @Test
    fun `master toggle is ignored while setup is incomplete`() {
        var toggled: Boolean? = null
        setHero(ObsyncUiState(), onToggleMaster = { toggled = it })

        composeRule.onNodeWithTag("master_toggle_button").assertTextEquals("OFF").performClick()

        assertNull(toggled)
    }

    @Test
    @OptIn(ExperimentalRoborazziApi::class)
    fun `screenshot hero when signed out`() {
        captureRoboImage(
            filePath = "src/test/screenshots/hero_signed_out.png",
            roborazziOptions = screenshotOptions(),
        ) {
            HeroUnderTest(uiState = ObsyncUiState())
        }
    }

    @Test
    @OptIn(ExperimentalRoborazziApi::class)
    fun `screenshot hero when sync is active`() {
        captureRoboImage(
            filePath = "src/test/screenshots/hero_sync_on.png",
            roborazziOptions = screenshotOptions(),
        ) {
            HeroUnderTest(uiState = readyState(masterEnabled = true))
        }
    }

    private fun readyState(masterEnabled: Boolean): ObsyncUiState = ObsyncUiState(
        settings = ObsyncSettings(
            accessToken = "ghp_test_token",
            authMethod = AuthMethod.PAT,
            githubUsername = "octocat",
            masterEnabled = masterEnabled,
        ),
        activeVault = VaultEntity(
            repoFullName = "octocat/vault",
            repoOwner = "octocat",
            repoName = "vault",
            cloneUrl = "https://github.com/octocat/vault.git",
            defaultBranch = "main",
            localPath = "/storage/emulated/0/Documents/Obsidian/vault",
            treeUri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FObsidian%2Fvault",
        ),
        systemStatus = SystemStatusState(
            hasCheckedSystem = true,
            hasAllFilesAccess = true,
            isAccessibilityEnabled = true,
            isBatteryOptimizationIgnored = true,
            gitDiagnostic = GitBinaryDiagnostic(
                isAvailable = true,
                binaryPath = "/data/user/0/com.aistudio.obsync.vxqmkz/lib/libgit.so",
                versionOutput = "git version 2.45.0",
                isCustomBinary = false,
            ),
            cloneExistsOnDisk = true,
        ),
    )
}

@Composable
private fun HeroUnderTest(
    uiState: ObsyncUiState,
    onToggleMaster: (Boolean) -> Unit = {},
) {
    ObsyncTheme {
        ObsyncHeroScreen(
            uiState = uiState,
            onToggleMaster = onToggleMaster,
            onOpenGitHubSheet = {},
            onDismissGitHubSheet = {},
            onOpenGitHubRenewalPage = {},
            onCompleteGitHubRenewalPage = {},
            onLaunchFolderPicker = {},
            onCloneNowClick = {},
            onRequestStorageAccess = {},
            onRequestBatteryOptimization = {},
            onRequestAccessibility = {},
            onDismissPermissionFeedback = {},
            onRetryGitCheck = {},
            onManualPull = {},
            onManualPush = {},
            onManualSync = {},
            onOpenConflictResolver = {},
            onDismissConflictResolver = {},
            onResolveConflict = { _: ConflictEntry, _: ConflictResolutionChoice -> },
            onToggleGitignorePattern = { _: String, _: Boolean -> },
            onAutoSyncChange = {},
            onSoundEffectsChange = {},
            onHapticsChange = {},
            onRemoveObsync = {},
            onSignOut = {},
            onClearSyncLogs = {},
            onSignInWithFirebaseGitHub = {},
            onOpenGitHubRepoPicker = {},
            onLinkGitHubAfterCollision = {},
            onReauthenticateGitHub = {},
            onDismissAuthCollision = {},
            onSignInWithPat = {},
            onRefreshRepos = {},
            onSearchQueryChange = {},
            onSelectRepo = { _: GitHubRepoDto -> },
            onRetryRepoValidation = { _: GitHubRepoDto -> },
            onConfirmValidatedRepo = {},
            onToggleSubfolder = {},
        )
    }
}

private fun screenshotOptions(): RoborazziOptions = RoborazziOptions(
    compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f),
)
