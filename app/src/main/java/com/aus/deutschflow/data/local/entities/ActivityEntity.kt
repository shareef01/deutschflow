package com.aus.deutschflow.data.local.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

// The portable backup contract also enforces these limits.
internal const val MAX_DAILY_XP = 100_000
internal const val MAX_LIFETIME_XP = 10_000_000
internal const val MAX_STREAK = 10_000

/**
 * Records daily XP gains for visualization in the Mastery Dashboard.
 * [date] is stored as a string in "YYYY-MM-DD" format for easy daily grouping.
 */
@Entity(tableName = "activity_log")
data class ActivityEntity(
    @PrimaryKey val date: String,
    val xpGained: Int,
    val timestamp: Long = System.currentTimeMillis(),
    val xpAwardsJson: String? = null,
)
