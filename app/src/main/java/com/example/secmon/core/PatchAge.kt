package com.example.secmon.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Security-patch age, as pure date logic so it is unit-testable.
 * A patch older than [STALE_DAYS] is flagged, but on end-of-life phones no newer
 * patch exists: the finding can be acknowledged (approved) instead of fixed.
 */
object PatchAge {
    const val STALE_DAYS = 180L

    /** Days between the patch date and [today], or null when the date will not parse. */
    fun ageDays(patch: String?, today: LocalDate = LocalDate.now()): Long? = runCatching {
        ChronoUnit.DAYS.between(LocalDate.parse(patch), today)
    }.getOrNull()

    fun isStale(patch: String?, today: LocalDate = LocalDate.now()): Boolean =
        (ageDays(patch, today) ?: 0L) > STALE_DAYS

    /** Plain-words age for screens: "about 7 months old", "over 2 years old". */
    fun describe(ageDays: Long): String = when {
        ageDays < 0 -> "dated in the future"
        ageDays < 31 -> "$ageDays days old"
        ageDays < 365 -> "about ${ageDays / 30} months old"
        else -> {
            val years = ageDays / 365
            val months = (ageDays % 365) / 30
            if (months == 0L) "over $years year${if (years == 1L) "" else "s"} old"
            else "about $years year${if (years == 1L) "" else "s"} $months months old"
        }
    }
}
