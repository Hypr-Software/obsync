package com.hypr.obsync.data.local

import kotlinx.coroutines.flow.Flow

interface TimingRepository {
    val habitsFlow: Flow<List<AppSwitchHabitEntity>>
    val modelStateFlow: Flow<TimingModelStateEntity?>
    val recentTransitionsFlow: Flow<List<TimingTransitionEntity>>

    suspend fun getAllHabits(): List<AppSwitchHabitEntity>
    suspend fun getHabit(packageName: String): AppSwitchHabitEntity?
    suspend fun upsertHabit(habit: AppSwitchHabitEntity)

    suspend fun getModelState(): TimingModelStateEntity?
    suspend fun upsertModelState(state: TimingModelStateEntity)

    suspend fun recordTransition(transition: TimingTransitionEntity, maxKeep: Int = DEFAULT_MAX_TRANSITIONS)
    suspend fun clearAll()

    companion object {
        const val DEFAULT_MAX_TRANSITIONS = 200
    }
}

class RoomTimingRepository(private val timingDao: TimingDao) : TimingRepository {
    override val habitsFlow: Flow<List<AppSwitchHabitEntity>> = timingDao.observeHabits()
    override val modelStateFlow: Flow<TimingModelStateEntity?> = timingDao.observeModelState()
    override val recentTransitionsFlow: Flow<List<TimingTransitionEntity>> = timingDao.observeRecentTransitions()

    override suspend fun getAllHabits(): List<AppSwitchHabitEntity> = timingDao.getAllHabits()

    override suspend fun getHabit(packageName: String): AppSwitchHabitEntity? = timingDao.getHabit(packageName)

    override suspend fun upsertHabit(habit: AppSwitchHabitEntity) = timingDao.upsertHabit(habit)

    override suspend fun getModelState(): TimingModelStateEntity? = timingDao.getModelState()

    override suspend fun upsertModelState(state: TimingModelStateEntity) = timingDao.upsertModelState(state)

    override suspend fun recordTransition(transition: TimingTransitionEntity, maxKeep: Int) {
        timingDao.insertTransition(transition)
        timingDao.pruneTransitions(maxKeep)
    }

    override suspend fun clearAll() {
        timingDao.clearHabits()
        timingDao.clearTransitions()
        timingDao.clearModelState()
    }
}
