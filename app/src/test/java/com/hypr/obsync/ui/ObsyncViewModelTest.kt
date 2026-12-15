package com.hypr.obsync.ui

import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import com.hypr.obsync.R
import com.hypr.obsync.data.github.AuthorizedReposResult
import com.hypr.obsync.data.github.GitHubOwnerDto
import com.hypr.obsync.data.github.GitHubRepoDto
import com.hypr.obsync.data.github.GitHubUserDto
import com.hypr.obsync.data.github.RepoValidationIssue
import com.hypr.obsync.data.github.RepoValidationResult
import com.hypr.obsync.data.prefs.AuthMethod
import com.hypr.obsync.data.prefs.ObsyncSettings
import com.hypr.obsync.sync.NetworkMonitor
import com.hypr.obsync.testing.FakeAppContainer
import com.hypr.obsync.testing.FakeGitHubRepository
import com.hypr.obsync.testing.FakeObsyncPreferences
import com.hypr.obsync.testing.FakeSyncOrchestrator
import com.hypr.obsync.testing.FakeTapticSoundEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ObsyncViewModelTest {
    private val mainDispatcher = UnconfinedTestDispatcher()
    private val collectScope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private var collectJob: Job? = null

    private lateinit var application: Application
    private lateinit var container: FakeAppContainer
    private lateinit var viewModel: ObsyncViewModel

    private val prefs: FakeObsyncPreferences get() = container.fakePreferences
    private val taptic: FakeTapticSoundEngine get() = container.fakeTapticSoundEngine
    private val repository: FakeGitHubRepository get() = container.fakeGitHubRepository
    private val orchestrator: FakeSyncOrchestrator get() = container.fakeSyncOrchestrator

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        application = ApplicationProvider.getApplicationContext()
        container = FakeAppContainer(application)
        viewModel = ObsyncViewModel(application, container)
        collectJob = collectScope.launch { viewModel.uiState.collect {} }
    }

    @After
    fun tearDown() {
        NetworkMonitor.overrideIsOnlineForTests = null
        collectJob?.cancel()
        collectScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `starts onboarding at welcome when signed out with no vault`() {
        val state = viewModel.uiState.value
        assertTrue(state.onboarding.isActive)
        assertEquals(OnboardingStep.WELCOME, state.onboarding.currentStep)
        assertTrue(prefs.state.value.onboardingInProgress)
    }

    @Test
    fun `advanceOnboardingStep walks forward through every step and clamps at the last`() {
        val expected = listOf(
            OnboardingStep.CONNECT_GITHUB,
            OnboardingStep.SELECT_REPO,
            OnboardingStep.PERMISSIONS,
            OnboardingStep.LOCATION_AND_CLONE,
            OnboardingStep.LOCATION_AND_CLONE,
        )

        expected.forEach { next ->
            viewModel.advanceOnboardingStep()
            assertEquals(next, viewModel.uiState.value.onboarding.currentStep)
        }
    }

    @Test
    fun `goBackOnboardingStep returns to the previous step and plays the undo cue`() {
        viewModel.setOnboardingStep(OnboardingStep.PERMISSIONS)

        viewModel.goBackOnboardingStep()

        assertEquals(OnboardingStep.SELECT_REPO, viewModel.uiState.value.onboarding.currentStep)
        assertTrue(taptic.playedCues.contains(com.hypr.obsync.feedback.FeedbackCue.UNDO))
    }

    @Test
    fun `goBackOnboardingStep stays at welcome`() {
        viewModel.goBackOnboardingStep()

        assertEquals(OnboardingStep.WELCOME, viewModel.uiState.value.onboarding.currentStep)
    }

    @Test
    fun `setSoundEffectsEnabled persists the setting and plays a toggle cue`() {
        viewModel.setSoundEffectsEnabled(false)

        assertFalse(prefs.state.value.soundEffectsEnabled)
        assertEquals(listOf(false), taptic.toggles)
    }

    @Test
    fun `setHapticsEnabled persists the setting and plays a toggle cue`() {
        viewModel.setHapticsEnabled(false)

        assertFalse(prefs.state.value.hapticsEnabled)
        assertEquals(listOf(false), taptic.toggles)
    }

    @Test
    fun `setMasterEnabled refuses to enable sync before setup is complete`() {
        viewModel.setMasterEnabled(true)

        assertFalse(prefs.state.value.masterEnabled)
        assertTrue(taptic.playedCues.contains(com.hypr.obsync.feedback.FeedbackCue.NUDGE))
    }

    @Test
    fun `signInWithPat rejects blank tokens without calling GitHub`() {
        viewModel.signInWithPat("   ")

        assertEquals(application.getString(R.string.error_pat_empty), viewModel.uiState.value.patErrorMessage)
        assertEquals(null, repository.lastPatToken)
        assertTrue(taptic.playedCues.contains(com.hypr.obsync.feedback.FeedbackCue.NUDGE))
    }

    @Test
    fun `signInWithPat success advances onboarding to select repository`() {
        NetworkMonitor.overrideIsOnlineForTests = true
        viewModel.setOnboardingStep(OnboardingStep.CONNECT_GITHUB)
        repository.patResult = Result.success(GitHubUserDto(login = "octocat"))
        repository.authorizedReposResult = AuthorizedReposResult.PatAuthorized(emptyList())

        viewModel.signInWithPat("  ghp_test_token  ")

        assertEquals("ghp_test_token", repository.lastPatToken)
        assertEquals(OnboardingStep.SELECT_REPO, viewModel.uiState.value.onboarding.currentStep)
        assertTrue(orchestrator.clearedAuthExpired.isNotEmpty())
        assertTrue(taptic.playedCues.contains(com.hypr.obsync.feedback.FeedbackCue.SEAL))
    }

    @Test
    fun `signInWithPat failure reports the error and does not advance`() {
        NetworkMonitor.overrideIsOnlineForTests = true
        viewModel.setOnboardingStep(OnboardingStep.CONNECT_GITHUB)
        repository.patResult = Result.failure(IllegalArgumentException("Bad credentials"))

        viewModel.signInWithPat("ghp_bad")

        assertEquals("Bad credentials", viewModel.uiState.value.patErrorMessage)
        assertEquals(OnboardingStep.CONNECT_GITHUB, viewModel.uiState.value.onboarding.currentStep)
        assertTrue(taptic.playedCues.contains(com.hypr.obsync.feedback.FeedbackCue.NUDGE))
    }

    @Test
    fun `openGitHubRepoPicker launches the GitHub App install url in a browser`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()

        viewModel.openGitHubRepoPicker(activity)

        val started = shadowOf(activity).nextStartedActivity
        assertNotNull(started)
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals("https://github.com/apps/obsisync/installations/new", started.dataString)
    }

    @Test
    fun `validateSelectedRepo flags auth refresh when token renewal fails`() {
        NetworkMonitor.overrideIsOnlineForTests = true
        prefs.state.value = expiredOAuthSettings()
        container.fakeGitHubOAuthManager.refreshResult =
            Result.failure(IllegalStateException("refresh failed"))

        viewModel.validateSelectedRepo(testRepo())

        val validation = viewModel.uiState.value.repoValidation as RepoValidationState.Invalid
        assertEquals(RepoValidationIssue.AUTH_REFRESH, validation.issue)
    }

    @Test
    fun `loadRepositories marks token renewal failure as requiring auth`() {
        NetworkMonitor.overrideIsOnlineForTests = true
        prefs.state.value = expiredOAuthSettings()
        container.fakeGitHubOAuthManager.refreshResult =
            Result.failure(IllegalStateException("refresh failed"))

        viewModel.loadRepositories()

        val state = viewModel.uiState.value
        assertEquals(application.getString(R.string.error_load_repos_session_expired), state.repoErrorMessage)
        assertTrue(state.repoErrorRequiresAuth)
    }

    private fun expiredOAuthSettings() = ObsyncSettings(
        masterEnabled = true,
        accessToken = "expired-token",
        authMethod = AuthMethod.OAUTH,
        githubUsername = "octocat",
        tokenExpiresAt = 1L,
    )

    private fun testRepo() = GitHubRepoDto(
        id = 1L,
        name = "MyVault",
        fullName = "octocat/MyVault",
        owner = GitHubOwnerDto(login = "octocat"),
        isPrivate = true,
        cloneUrl = "https://github.com/octocat/MyVault.git",
        defaultBranch = "main",
    )
}
