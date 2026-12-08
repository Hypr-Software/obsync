package com.hypr.obsync.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TimingDao {
    @Query("SELECT * FROM app_switch_habits ORDER BY lastSwitchTimestamp DESC")
    fun observeHabits(): Flow<List<AppSwitchHabitEntity>>

    @Query("SELECT * FROM app_switch_habits")
    suspend fun getAllHabits(): List<AppSwitchHabitEntity>

    @Query("SELECT * FROM app_switch_habits WHERE packageName = :packageName LIMIT 1")
    suspend fun getHabit(packageName: String): AppSwitchHabitEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHabit(habit: AppSwitchHabitEntity)

    @Query("SELECT * FROM timing_model_state WHERE id = 1 LIMIT 1")
    fun observeModelState(): Flow<TimingModelStateEntity?>

    @Query("SELECT * FROM timing_model_state WHERE id = 1 LIMIT 1")
    suspend fun getModelState(): TimingModelStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModelState(state: TimingModelStateEntity)

    @Query("SELECT * FROM timing_transitions ORDER BY timestampMs DESC LIMIT 50")
    fun observeRecentTransitions(): Flow<List<TimingTransitionEntity>>

    @Insert
    suspend fun insertTransition(transition: TimingTransitionEntity)

    @Query(
        "DELETE FROM timing_transitions WHERE id NOT IN " +
            "(SELECT id FROM timing_transitions ORDER BY timestampMs DESC LIMIT :keep)",
    )
    suspend fun pruneTransitions(keep: Int)

    @Query("DELETE FROM app_switch_habits")
    suspend fun clearHabits()

    @Query("DELETE FROM timing_transitions")
    suspend fun clearTransitions()

    @Query("DELETE FROM timing_model_state")
    suspend fun clearModelState()
}
