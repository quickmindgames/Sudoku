package com.quickmindgames.sudoku.data.util

import android.content.Context
import com.quickmindgames.sudoku.data.repository.StatisticsRepository

/**
 * Records game completions in the statistics database.
 *
 * The functions suspend until the row is written. Callers that must not lose the row when
 * the screen closes (a ViewModel cleared right after the game ends) call them inside
 * `NonCancellable`, instead of starting a write they don't wait for.
 */
object GameCompletionRecorder {

    /**
     * Record a completed regular game
     */
    suspend fun recordGameCompletion(
        context: Context,
        difficulty: String,
        isWon: Boolean,
        mistakes: Int,
        score: Int,
        timeSeconds: Int,
        mode: String = "regular"
    ) {
        val key = if (mode == "streak") "streak" else difficulty
        StatisticsRepository(context).recordGameCompletion(
            difficulty = key,
            isWon = isWon,
            mistakes = mistakes,
            score = score,
            timeSeconds = timeSeconds
        )
    }

    /**
     * Record a completed streak game
     */
    suspend fun recordStreakGameCompletion(
        context: Context,
        streakDay: Int,
        isWon: Boolean,
        score: Int,
        timeSeconds: Int
    ) {
        StatisticsRepository(context).recordStreakGameCompletion(
            streakDay = streakDay,
            isWon = isWon,
            score = score,
            timeSeconds = timeSeconds
        )
    }
}
