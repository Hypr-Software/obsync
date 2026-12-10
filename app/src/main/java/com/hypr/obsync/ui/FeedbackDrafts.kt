package com.hypr.obsync.ui

import com.hypr.obsync.data.feedback.FeedbackType

data class FeedbackDraftState(
    val title: String = "",
    val description: String = "",
    val includeDiagnostics: Boolean = false,
    val errorMessage: String = "",
)

data class FeedbackDraftsState(
    val feature: FeedbackDraftState = FeedbackDraftState(includeDiagnostics = false),
    val bug: FeedbackDraftState = FeedbackDraftState(includeDiagnostics = true),
) {
    fun forType(type: FeedbackType): FeedbackDraftState = when (type) {
        FeedbackType.FEATURE -> feature
        FeedbackType.BUG -> bug
    }

    fun update(type: FeedbackType, transform: (FeedbackDraftState) -> FeedbackDraftState): FeedbackDraftsState =
        when (type) {
            FeedbackType.FEATURE -> copy(feature = transform(feature))
            FeedbackType.BUG -> copy(bug = transform(bug))
        }

    fun reset(type: FeedbackType): FeedbackDraftsState = when (type) {
        FeedbackType.FEATURE -> copy(feature = FeedbackDraftState(includeDiagnostics = false))
        FeedbackType.BUG -> copy(bug = FeedbackDraftState(includeDiagnostics = true))
    }
}
