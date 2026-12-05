package com.quickmindgames.sudoku.presentation.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.quickmindgames.sudoku.data.preferences.AppPreferences
import com.quickmindgames.sudoku.data.repository.StatisticsRepository
import com.quickmindgames.sudoku.data.score.TotalScoreManager
import com.quickmindgames.sudoku.data.state.GameStateManager
import com.quickmindgames.sudoku.data.state.StreakState
import com.quickmindgames.sudoku.data.state.StreakStateManager
import com.quickmindgames.sudoku.domain.model.Difficulty
import com.quickmindgames.sudoku.domain.util.DifficultyUnlocks
import com.quickmindgames.sudoku.domain.util.StreakRules
import com.quickmindgames.sudoku.domain.util.StreakStatus
import com.quickmindgames.sudoku.utils.CurrentDateProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

data class HomeScreenState(
    val hasSavedGame: Boolean = false,
    val savedGameDifficulty: Difficulty? = null,
    val savedGameTimeSeconds: Int = 0,
    val doublePointsBoosterWallet: Int = 0,
    val streakShieldWallet: Int = 0,
    val streakCount: Int = 0,
    val completedToday: Boolean = false,
    val hasActiveToday: Boolean = false,
    val streakDialog: HomeStreakDialog? = null,
    val totalScore: Int = 0,
    /** `null` until the win counts have loaded: show a neutral state, not "locked". */
    val difficultyUnlocks: DifficultyUnlocks? = null
)

enum class HomeStreakDialog {
    BROKEN,
    REMINDER,
    SHIELD
}

enum class ProtectStreakResult {
    PROTECTED,
    SHIELD_UNAVAILABLE,
    NO_LONGER_ELIGIBLE
}

class HomeViewModel(context: Context) : ViewModel() {
    private val appContext = context.applicationContext
    private val gameStateManager = GameStateManager.getInstance(appContext)
    private val streakStateManager = StreakStateManager.getInstance(appContext)
    private val totalScoreManager = TotalScoreManager.getInstance(appContext)
    private val appPreferences = AppPreferences.getInstance(appContext)
    private val currentDateProvider = CurrentDateProvider()
    private val statisticsRepository = StatisticsRepository(appContext)

    private val streakDecisionMutex = Mutex()

    private val _uiState = MutableStateFlow(HomeScreenState())
    val uiState = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            // Loaded once per Home ViewModel and kept up to date, so the difficulty sheet
            // already has the real unlock state when it opens (no locked → unlocked flash).
            statisticsRepository.getDifficultyUnlocks()
                .catch { error -> Log.e(TAG, "Couldn't load difficulty unlocks", error) }
                .collect { unlocks ->
                    _uiState.update { it.copy(difficultyUnlocks = unlocks) }
                }
        }
        viewModelScope.launch {
            gameStateManager.getSavedGameState().collect { savedGame ->
                _uiState.update {
                    it.copy(
                        hasSavedGame = savedGame != null,
                        savedGameDifficulty = savedGame?.difficulty,
                        savedGameTimeSeconds = savedGame?.timeSeconds ?: 0
                    )
                }
            }
        }
        viewModelScope.launch {
            totalScoreManager.totalScore.collect { totalScore ->
                _uiState.update { it.copy(totalScore = totalScore) }
            }
        }
        viewModelScope.launch {
            appPreferences.doublePointsBoosterWallet.collect { wallet ->
                _uiState.update { it.copy(doublePointsBoosterWallet = wallet) }
            }
        }
        viewModelScope.launch {
            combine(
                streakStateManager.getReminderShown(),
                streakStateManager.getStreakState(),
                appPreferences.streakShieldWallet,
                currentDateProvider.today
            ) { reminderShown, savedStreak, shieldWallet, today ->
                StreakInputs(reminderShown, savedStreak, shieldWallet, today)
            }.collect { inputs ->
                updateStreakState(
                    inputs.reminderShown,
                    inputs.savedStreak,
                    inputs.shieldWallet,
                    inputs.today
                )
            }
        }
        viewModelScope.launch { currentDateProvider.tickAtMidnight() }
    }

    /** Re-reads the current date, e.g. when the screen resumes after midnight. */
    fun refreshDate() {
        currentDateProvider.refresh()
    }

    private data class StreakInputs(
        val reminderShown: Boolean,
        val savedStreak: StreakState?,
        val shieldWallet: Int,
        val today: LocalDate
    )

    private suspend fun updateStreakState(
        reminderShown: Boolean,
        savedStreak: StreakState?,
        shieldWallet: Int,
        currentDate: LocalDate
    ) {
        val today = currentDate.toString()
        val streak = savedStreak ?: StreakState(0, null, null, null)
        var streakDialog = _uiState.value.streakDialog
        var resetBrokenStreak = false
        val status = StreakRules.status(
            streakCount = streak.streakCount,
            lastCompletedDate = streak.lastCompletedDate?.let(LocalDate::parse),
            today = currentDate,
            hasShield = shieldWallet > 0
        )

        when (status) {
            StreakStatus.ON_TRACK -> {
                if (streakDialog == HomeStreakDialog.SHIELD) streakDialog = null
            }

            // Missed 1 day: the free grace day for everyone, shield or not.
            StreakStatus.GRACE -> {
                if (streakDialog == HomeStreakDialog.SHIELD) streakDialog = null
                if (!reminderShown) streakDialog = HomeStreakDialog.REMINDER
            }

            // Missed 2 days with a shield: always ask, until the player chooses.
            StreakStatus.SHIELD_NEEDED -> streakDialog = HomeStreakDialog.SHIELD

            StreakStatus.BROKEN -> {
                streakDialog = HomeStreakDialog.BROKEN
                resetBrokenStreak = true
            }
        }

        _uiState.update {
            it.copy(
                streakShieldWallet = shieldWallet,
                streakCount = streak.streakCount,
                completedToday = streak.lastCompletedDate == today,
                hasActiveToday = streak.activeDate == today &&
                    streak.activeGame?.hasStarted() == true,
                streakDialog = streakDialog
            )
        }
        if (resetBrokenStreak) {
            streakStateManager.saveStreakState(StreakState(0, null, null, null))
        }
    }

    fun onStreakReminderDialogShown() {
        viewModelScope.launch {
            streakStateManager.setReminderShown(true)
        }
    }

    fun onStreakShieldDialogShown() {
        viewModelScope.launch {
            streakStateManager.setReminderShown(true)
        }
    }

    /** One shield decision at a time: a double tap must not spend two shields. */
    suspend fun protectStreak(): ProtectStreakResult = streakDecisionMutex.withLock {
        val savedStreak = streakStateManager.getStreakState().first()
        val currentDate = LocalDate.now()
        val protectedStreak = savedStreak?.protectMissedDay(currentDate)
        if (protectedStreak == null) {
            // The day changed while the dialog was open: a shield no longer applies.
            val status = StreakRules.status(
                streakCount = savedStreak?.streakCount ?: 0,
                lastCompletedDate = savedStreak?.lastCompletedDate?.let(LocalDate::parse),
                today = currentDate,
                hasShield = true
            )
            val broken = status == StreakStatus.BROKEN
            _uiState.update {
                it.copy(streakDialog = if (broken) HomeStreakDialog.BROKEN else null)
            }
            if (broken) streakStateManager.saveStreakState(StreakState(0, null, null, null))
            return@withLock ProtectStreakResult.NO_LONGER_ELIGIBLE
        }

        // Save the protected streak before taking the shield. In the other order, the
        // wallet update would reach the Home collector while the streak still shows 2
        // missed days and no shield, and it would reset the streak.
        streakStateManager.saveStreakState(protectedStreak)
        if (!appPreferences.consumeStreakShield()) {
            // No shield left after 2 missed days: the streak is lost.
            streakStateManager.saveStreakState(StreakState(0, null, null, null))
            _uiState.update { it.copy(streakDialog = HomeStreakDialog.BROKEN) }
            return@withLock ProtectStreakResult.SHIELD_UNAVAILABLE
        }
        streakStateManager.setReminderShown(false)
        _uiState.update { it.copy(streakDialog = null) }
        ProtectStreakResult.PROTECTED
    }

    /** The player chose "Let streak reset" instead of using a shield. */
    suspend fun restartStreak() = streakDecisionMutex.withLock {
        streakStateManager.saveStreakState(StreakState(0, null, null, null))
        streakStateManager.setReminderShown(false)
        _uiState.update { it.copy(streakDialog = null) }
    }

    fun dismissStreakDialog() {
        _uiState.update { it.copy(streakDialog = null) }
    }

    companion object {
        private const val TAG = "HomeViewModel"

        fun factory(context: Context): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                HomeViewModel(context)
            }
        }
    }
}
