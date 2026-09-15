package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Start / Stop / Duration linking for the workout edit dialog (#workout-edit-times).
 *
 * Editing any one of the three updates the others, so the two directions must agree on both platforms:
 * a stop time picked here becomes a whole-minute duration, and that duration becomes the same stop time
 * again. The expected values below are the VERBATIM stdout of the Swift twin compiled standalone
 * (`swiftc -O main.swift`), not values read off the Kotlin implementation — per CLAUDE.md, parity is
 * proven by oracle. The cases cover every rounding boundary (29/30/31 s, 89/90/91 s, 3629/3630 s) and
 * the degenerate spans where a stop time lands on or before the start.
 */
class WorkoutTimeLinkTest {

    private val start = 1_700_000_000L

    @Test
    fun durationMinBetween_matchesTheSwiftOracle() {
        val expected = mapOf(
            -3600L to 1, -60L to 1, -1L to 1, 0L to 1, 1L to 1,
            29L to 1, 30L to 1, 31L to 1, 59L to 1, 60L to 1, 61L to 1,
            89L to 1, 90L to 2, 91L to 2, 119L to 2, 120L to 2, 121L to 2,
            2_700L to 45, 3_600L to 60, 3_629L to 60, 3_630L to 61, 5_400L to 90, 86_400L to 1440,
        )
        for ((span, minutes) in expected) {
            assertEquals(
                "span ${span}s",
                minutes,
                WorkoutEditing.durationMinBetween(start, start + span),
            )
        }
    }

    @Test
    fun endSecFrom_matchesTheSwiftOracle() {
        val expected = mapOf(
            1 to 60L, 2 to 120L, 5 to 300L, 45 to 2_700L, 46 to 2_760L,
            90 to 5_400L, 1_439 to 86_340L, 1_440 to 86_400L,
        )
        for ((minutes, span) in expected) {
            assertEquals(
                "$minutes min",
                start + span,
                WorkoutEditing.endSecFrom(start, minutes),
            )
        }
    }

    /** A duration set from a picked stop time survives being turned back into a stop time. */
    @Test
    fun roundTrip_matchesTheSwiftOracle() {
        for (minutes in listOf(1, 7, 45, 90, 1_440)) {
            val end = WorkoutEditing.endSecFrom(start, minutes)
            assertEquals("$minutes min", minutes, WorkoutEditing.durationMinBetween(start, end))
        }
    }
}
