package com.hypr.obsync.sync

import com.hypr.obsync.data.local.SyncTrigger
import com.hypr.obsync.sync.dispatch.BackgroundSyncDispatcher
import com.hypr.obsync.sync.dispatch.DispatcherStrategyKind
import com.hypr.obsync.sync.dispatch.TransferKind
import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundSyncDispatcherStrategyTest {

    @Test
    fun `api 31 to 33 route user initiated transfers to work manager expedited`() {
        assertEquals(
            DispatcherStrategyKind.WORK_MANAGER_EXPEDITED,
            BackgroundSyncDispatcher.selectUserInitiatedStrategy(sdkInt = 31),
        )
        assertEquals(
            DispatcherStrategyKind.WORK_MANAGER_EXPEDITED,
            BackgroundSyncDispatcher.selectUserInitiatedStrategy(sdkInt = 32),
        )
        assertEquals(
            DispatcherStrategyKind.WORK_MANAGER_EXPEDITED,
            BackgroundSyncDispatcher.selectUserInitiatedStrategy(sdkInt = 33),
        )
    }

    @Test
    fun `api 34 and above route user initiated transfers to uidt`() {
        assertEquals(
            DispatcherStrategyKind.API34_UIDT,
            BackgroundSyncDispatcher.selectUserInitiatedStrategy(sdkInt = 34),
        )
        assertEquals(
            DispatcherStrategyKind.API34_UIDT,
            BackgroundSyncDispatcher.selectUserInitiatedStrategy(sdkInt = 35),
        )
        assertEquals(
            DispatcherStrategyKind.API34_UIDT,
            BackgroundSyncDispatcher.selectUserInitiatedStrategy(sdkInt = 36),
        )
    }

    @Test
    fun `background deferred pushes always use work manager expedited`() {
        assertEquals(
            DispatcherStrategyKind.WORK_MANAGER_EXPEDITED,
            BackgroundSyncDispatcher.selectBackgroundStrategy(),
        )
    }

    @Test
    fun `transfer kinds map to expected sync triggers`() {
        assertEquals(SyncTrigger.MANUAL_SYNC, TransferKind.USER_INITIATED_MANUAL_SYNC.toSyncTrigger())
        assertEquals(SyncTrigger.MANUAL_PULL, TransferKind.USER_INITIATED_PULL.toSyncTrigger())
        assertEquals(SyncTrigger.MANUAL_PUSH, TransferKind.USER_INITIATED_PUSH.toSyncTrigger())
        assertEquals(SyncTrigger.CLONE, TransferKind.USER_INITIATED_CLONE.toSyncTrigger())
        assertEquals(SyncTrigger.OBSIDIAN_EXIT, TransferKind.BACKGROUND_DEFERRED_PUSH.toSyncTrigger())
    }
}
