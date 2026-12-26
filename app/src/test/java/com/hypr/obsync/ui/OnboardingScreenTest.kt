package com.hypr.obsync.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.hypr.obsync.config.DistributionConfig
import com.hypr.obsync.data.github.GitHubRepoDto
import com.hypr.obsync.ui.screens.OnboardingScreen
import com.hypr.obsync.ui.theme.ObsyncTheme
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OnboardingScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `welcome step shows title tagline and stepper and advances on primary cta`() {
        var advanced = 0
        composeRule.setContent {
            OnboardingUnderTest(
                uiState = onboardingState(OnboardingStep.WELCOME),
                onAdvanceStep = { advanced++ },
            )
        }

        composeRule.onNode(hasTestTag("onboarding_step_title") and hasText("Welcome to Obsync")).assertExists()
        composeRule.onNodeWithTag("onboarding_welcome_tagline").assertExists()
        composeRule.onNodeWithTag("onboarding_stepper_bars").assertExists()
        composeRule.onNodeWithTag("onboarding_horizontal_pager").assertExists()

        composeRule.onNode(hasTestTag("onboarding_primary_cta_button") and hasText("Get Started")).performClick()
        assertEquals(1, advanced)
    }

    @Test
    fun `connect github step starts firebase github sign in`() {
        assumeFalse("OAuth sign-in is disabled in GitHub offline builds", DistributionConfig.isGitHubDist)
        var signIn = 0
        composeRule.setContent {
            OnboardingUnderTest(
                uiState = onboardingState(OnboardingStep.CONNECT_GITHUB),
                onSignInWithGitHub = { signIn++ },
            )
        }

        composeRule.onNode(hasTestTag("onboarding_step_title") and hasText("Connect to GitHub")).assertExists()
        composeRule.onNode(hasTestTag("onboarding_primary_cta_button") and hasText("Continue with GitHub")).performClick()
        assertEquals(1, signIn)
    }

    @Test
    @OptIn(ExperimentalRoborazziApi::class)
    fun `screenshot onboarding welcome`() {
        captureRoboImage(
            filePath = "src/test/screenshots/onboarding_welcome.png",
            roborazziOptions = screenshotOptions(),
        ) {
            OnboardingUnderTest(uiState = onboardingState(OnboardingStep.WELCOME))
        }
    }

    private fun onboardingState(step: OnboardingStep): ObsyncUiState = ObsyncUiState(
        onboarding = OnboardingUiState(
            isHydrated = true,
            isActive = true,
            currentStep = step,
        ),
    )
}

@Composable
private fun OnboardingUnderTest(
    uiState: ObsyncUiState,
    onAdvanceStep: () -> Unit = {},
    onSignInWithGitHub: () -> Unit = {},
) {
    ObsyncTheme {
        OnboardingScreen(
            uiState = uiState,
            cloneOutcomeEvents = emptyFlow(),
            onSetStep = {},
            onAdvanceStep = onAdvanceStep,
            onBackStep = {},
            onRetryGitCheck = {},
            onSignInWithGitHub = onSignInWithGitHub,
            onSignInWithPat = {},
            onSignOut = {},
            onOpenGitHubRepoPicker = {},
            onRefreshRepos = {},
            onSearchQueryChange = {},
            onSelectRepo = { _: GitHubRepoDto -> },
            onRetryRepoValidation = { _: GitHubRepoDto -> },
            onRequestStorageAccess = {},
            onRequestAccessibility = {},
            onRequestBatteryOptimization = {},
            onDismissPermissionFeedback = {},
            onLaunchFolderPicker = {},
            onConfirmAndClone = {},
        )
    }
}

private fun screenshotOptions(): RoborazziOptions = RoborazziOptions(
    compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f),
)
