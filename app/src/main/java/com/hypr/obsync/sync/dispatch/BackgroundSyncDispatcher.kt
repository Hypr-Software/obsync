package com.hypr.obsync.sync.dispatch

import android.content.Context
import android.os.Build
import com.hypr.obsync.data.local.SyncTrigger

enum class DispatcherStrategyKind {
    API34_UIDT,
    WORK_MANAGER_EXPEDITED,
}

enum class TransferKind {
    USER_INITIATED_MANUAL_SYNC,
    USER_INITIATED_PULL,
    USER_INITIATED_PUSH,
    USER_INITIATED_CLONE,
    BACKGROUND_DEFERRED_PUSH,
    ;

    fun toSyncTrigger(): SyncTrigger = when (this) {
        USER_INITIATED_MANUAL_SYNC -> SyncTrigger.MANUAL_SYNC
        USER_INITIATED_PULL -> SyncTrigger.MANUAL_PULL
        USER_INITIATED_PUSH -> SyncTrigger.MANUAL_PUSH
        USER_INITIATED_CLONE -> SyncTrigger.CLONE
        BACKGROUND_DEFERRED_PUSH -> SyncTrigger.OBSIDIAN_EXIT
    }
}

data class TransferDispatchResult(
    val strategy: DispatcherStrategyKind,
    val scheduled: Boolean,
)

/**
 * Strategy interface isolating Android 14+ User-Initiated Data Transfer (UIDT) jobs
 * (strictly for user-initiated actions: manual sync, pull, push, clone) from background
 * screen-off / deferred pushes (always routed through WorkManager expedited jobs).
 */
interface BackgroundSyncDispatcher {
    fun userInitiatedStrategyKind(): DispatcherStrategyKind

    fun dispatchUserInitiatedTransfer(kind: TransferKind): TransferDispatchResult

    fun dispatchDeferredPush(
        delayMs: Long,
        reason: String,
        checkStatusFirst: Boolean = false,
        dirtyGeneration: Long = -1L,
    ): TransferDispatchResult

    fun cancelDeferredPush()

    companion object {
        /**
         * Pure selector so JVM unit tests can assert API 31–33 vs API 34+ routing.
         */
        fun selectUserInitiatedStrategy(sdkInt: Int): DispatcherStrategyKind = if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            DispatcherStrategyKind.API34_UIDT
        } else {
            DispatcherStrategyKind.WORK_MANAGER_EXPEDITED
        }

        fun selectBackgroundStrategy(): DispatcherStrategyKind = DispatcherStrategyKind.WORK_MANAGER_EXPEDITED

        fun create(
            context: Context,
            sdkInt: Int = Build.VERSION.SDK_INT,
        ): BackgroundSyncDispatcher {
            val wmDispatcher = WorkManagerExpeditedDispatcher(context.applicationContext)
            val userInitiatedStrategy = selectUserInitiatedStrategy(sdkInt)
            val uidtDispatcher = if (
                userInitiatedStrategy == DispatcherStrategyKind.API34_UIDT &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            ) {
                Api34UidtDispatcher(
                    context = context.applicationContext,
                    fallback = wmDispatcher,
                )
            } else {
                wmDispatcher
            }
            return CompositeBackgroundSyncDispatcher(
                userInitiatedDispatcher = uidtDispatcher,
                backgroundDispatcher = wmDispatcher,
                activeUserInitiatedKind = userInitiatedStrategy,
            )
        }
    }
}

class CompositeBackgroundSyncDispatcher(
    private val userInitiatedDispatcher: BackgroundSyncDispatcher,
    private val backgroundDispatcher: BackgroundSyncDispatcher,
    private val activeUserInitiatedKind: DispatcherStrategyKind,
) : BackgroundSyncDispatcher {
    override fun userInitiatedStrategyKind(): DispatcherStrategyKind = activeUserInitiatedKind

    override fun dispatchUserInitiatedTransfer(kind: TransferKind): TransferDispatchResult = userInitiatedDispatcher.dispatchUserInitiatedTransfer(kind)

    override fun dispatchDeferredPush(
        delayMs: Long,
        reason: String,
        checkStatusFirst: Boolean,
        dirtyGeneration: Long,
    ): TransferDispatchResult = backgroundDispatcher.dispatchDeferredPush(
        delayMs = delayMs,
        reason = reason,
        checkStatusFirst = checkStatusFirst,
        dirtyGeneration = dirtyGeneration,
    )

    override fun cancelDeferredPush() {
        backgroundDispatcher.cancelDeferredPush()
    }
}
