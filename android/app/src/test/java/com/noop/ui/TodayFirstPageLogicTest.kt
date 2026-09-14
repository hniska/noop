package com.noop.ui

import com.noop.data.DailyMetric
import com.noop.data.SleepSession
import com.noop.data.WorkoutRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Own-build Today first page: the compact "Last night" summary and the "Today's activities" list.
 * Twin of the Swift `TodayFirstPageTests` (same inputs, same expected values).
 */
class TodayFirstPageLogicTest {

    private val dayStart = 1_700_000_000L

    private fun day(sleepMin: Double?, deep: Double? = null, rem: Double? = null, light: Double? = null) =
        DailyMetric(deviceId = "my-whoop", day = "2023-11-14", totalSleepMin = sleepMin, deepMin = deep, remMin = rem, lightMin = light)

    private fun session(start: Long, end: Long, adjustedStart: Long? = null) =
        SleepSession(deviceId = "my-whoop", startTs = start, endTs = end, startTsAdjusted = adjustedStart)

    private fun workout(start: Long, sport: String) =
        WorkoutRow(deviceId = "my-whoop", startTs = start, endTs = start + 1800, sport = sport,
                   source = "my-whoop", durationS = 1800.0)

    // Last night

    @Test
    fun noSleepAnywhere_yieldsNull() {
        assertNull(lastNightSummary(null, emptyList(), dayStart, null))
        assertNull(lastNightSummary(day(null), emptyList(), dayStart, 80.0))
    }

    @Test
    fun picksTheLongestSessionThatEndsOnTheDay_notANap() {
        val night = session(dayStart - 3600, dayStart + 7 * 3600)
        val nap = session(dayStart + 14 * 3600, dayStart + 14 * 3600 + 1800)
        assertEquals(
            LastNightSummary(asleepMin = 450.0, bedTs = dayStart - 3600, wakeTs = dayStart + 7 * 3600,
                             restPct = 84.0, deepMin = 90.0, remMin = 100.0, lightMin = 230.0),
            lastNightSummary(day(450.0, 90.0, 100.0, 230.0), listOf(nap, night), dayStart, 84.0),
        )
    }

    @Test
    fun bedTimeUsesTheUserAdjustedStart() {
        val night = session(dayStart - 3600, dayStart + 6 * 3600, adjustedStart = dayStart - 1800)
        val s = lastNightSummary(null, listOf(night), dayStart, null)
        assertEquals(dayStart - 1800, s?.bedTs)
        // No daily row: asleep time falls back to the session span (6.5 h).
        assertEquals(390.0, s?.asleepMin)
    }

    @Test
    fun sessionThatEndedBeforeTheDay_isIgnored() {
        val previousNight = session(dayStart - 30 * 3600, dayStart - 22 * 3600)
        assertNull(lastNightSummary(null, listOf(previousNight), dayStart, null))
    }

    @Test
    fun dailyRowWithoutSession_stillShowsDuration() {
        assertEquals(
            LastNightSummary(asleepMin = 420.0, bedTs = null, wakeTs = null, restPct = null,
                             deepMin = null, remMin = null, lightMin = null),
            lastNightSummary(day(420.0), emptyList(), dayStart, null),
        )
    }

    // Today's activities

    @Test
    fun listsEveryActivityInTheWindow_oldestFirst() {
        val rows = listOf(
            workout(dayStart + 17 * 3600, "Running"),
            workout(dayStart - 600, "Cycling"),
            workout(dayStart + 8 * 3600, "Walking"),
            workout(dayStart + 86_400, "Rowing"),
            workout(dayStart + 12 * 3600, "Strength Trainer"),
        )
        assertEquals(
            listOf("Walking", "Strength Trainer", "Running"),
            todayActivities(rows, dayStart, dayStart + 86_400).map { it.sport },
        )
    }

    @Test
    fun noActivities_yieldsEmpty() {
        assertTrue(todayActivities(emptyList(), dayStart, dayStart + 86_400).isEmpty())
    }
}
