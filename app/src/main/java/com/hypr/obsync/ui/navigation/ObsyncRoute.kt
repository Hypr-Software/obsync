package com.hypr.obsync.ui.navigation

import com.hypr.obsync.ui.screens.EngineHubTab
import kotlinx.serialization.Serializable

/**
 * Type-safe Navigation Compose route keys replacing manual boolean/enum screen switching.
 */
sealed interface ObsyncRoute {
    @Serializable
    data object Onboarding : ObsyncRoute

    @Serializable
    data object Hero : ObsyncRoute

    @Serializable
    data object Gitignore : ObsyncRoute

    @Serializable
    data object SyncHistory : ObsyncRoute

    @Serializable
    data object GitHubRenewal : ObsyncRoute

    @Serializable
    data class EngineHub(val initialTab: String = EngineHubTab.REVIEW.name) : ObsyncRoute

    @Serializable
    data class Feedback(val kind: String) : ObsyncRoute

    @Serializable
    data object About : ObsyncRoute
}
