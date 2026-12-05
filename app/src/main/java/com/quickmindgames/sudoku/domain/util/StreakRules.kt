package com.quickmindgames.sudoku.domain.util

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Where a streak stands today, based on the last completed streak day. */
enum class StreakStatus {
    /** No streak, played yesterday or today, or the clock went backwards. */
    ON_TRACK,

    /** Missed 1 day: the free grace day for every player. Play today to keep the streak. */
    GRACE,

    /** Missed 2 days and a shield is in the wallet: the player must choose to use it or not. */
    SHIELD_NEEDED,

    /** Missed 2 days with no shield, or 3+ days: the streak is lost. */
    BROKEN
}

/**
 * The missed-day rules for the daily streak:
 *
 * | Days since last completed | No shield    | Has a shield   |
 * |---------------------------|--------------|----------------|
 * | 0–1                       | on track     | on track       |
 * | 2 (missed 1 day)          | grace        | grace          |
 * | 3 (missed 2 days)         | broken       | shield needed  |
 * | 4+                        | broken       | broken         |
 *
 * Using a shield moves the last completed day to yesterday, so the player is back on track
 * and has to play today.
 */
object StreakRules {

    fun status(
        streakCount: Int,
        lastCompletedDate: LocalDate?,
        today: LocalDate,
        hasShield: Boolean
    ): StreakStatus {
        if (streakCount <= 0 || lastCompletedDate == null) return StreakStatus.ON_TRACK
        return when (daysSince(lastCompletedDate, today)) {
            in Long.MIN_VALUE..1L -> StreakStatus.ON_TRACK
            2L -> StreakStatus.GRACE
            3L -> if (hasShield) StreakStatus.SHIELD_NEEDED else StreakStatus.BROKEN
            else -> StreakStatus.BROKEN
        }
    }

    /**
     * Whether a streak win today extends the saved streak. `false` means the streak was
     * lost (2+ missed days and no shield used), so the win starts a new streak at day 1.
     */
    fun winContinuesStreak(lastCompletedDate: LocalDate?, today: LocalDate): Boolean =
        lastCompletedDate == null || daysSince(lastCompletedDate, today) <= 2L

    /** The last completed date after a shield is used: yesterday. */
    fun protectedLastCompletedDate(today: LocalDate): LocalDate = today.minusDays(1)

    /**
     * The streak days still worth counting for hint milestones: the saved count while the
     * streak can still be kept (including a pending shield decision), otherwise 0.
     */
    fun liveStreakDays(
        streakCount: Int,
        lastCompletedDate: LocalDate?,
        today: LocalDate
    ): Int {
        if (lastCompletedDate == null) return 0
        return if (daysSince(lastCompletedDate, today) in 0L..3L) streakCount else 0
    }

    private fun daysSince(date: LocalDate, today: LocalDate): Long =
        ChronoUnit.DAYS.between(date, today)
}
