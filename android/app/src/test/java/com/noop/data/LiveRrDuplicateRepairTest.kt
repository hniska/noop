package com.noop.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #1118: pure-classifier tests for [LiveRrDuplicateRepair], synthetic (no DB). Mirrors the scenarios the
 * Python prototype validated against the real phone DB: interleaved live+history doubles a minute's
 * coverage and only the LIVE copy is chosen for deletion; a lone live stream or a lone (post-disconnect)
 * historical dump is never touched; a doubled minute whose HISTORY coverage is too thin to trust is left
 * alone; and paging the same rows across two `feed()` calls agrees with feeding them in one call.
 */
class LiveRrDuplicateRepairTest {
    private val baseTs = 28_333_333L * 60L // a clean multiple of 60 so minute math in assertions is exact

    private fun row(rowid: Long, ts: Long, rrMs: Int) = LiveRrDuplicateRepair.RrRow(rowid, ts, rrMs)

    /** (a) 30 minutes of live beats (~950ms, ~1/s), with a historical re-offload of the first 15 minutes'
     *  beats (correct 1000ms value) landing LATER (higher rowid, so it lags behind the already-advanced
     *  live frontier). Expect exactly the live rows of the doubled first 15 minutes deleted; the
     *  live-only back 15 minutes are untouched. */
    @Test
    fun interleavedLiveAndHistoryDeletesOnlyTheDoubledMinutesLiveRows() {
        val rows = mutableListOf<LiveRrDuplicateRepair.RrRow>()
        var rowid = 1L
        // Live: 30 minutes, 60 beats/minute (one per second), 950ms each.
        for (minute in 0 until 30) {
            for (second in 0 until 60) {
                rows.add(row(rowid++, baseTs + minute * 60 + second, 950))
            }
        }
        // History: re-offload of the first 15 minutes only, seconds 5..59 (55 beats/minute, 1000ms each),
        // each beat's ts pulled 1-5s EARLIER than its live counterpart so it never crosses into the
        // previous minute's bucket. Landing later in rowid order, well behind the frontier the live loop
        // above already pushed to minute 29.
        for (minute in 0 until 15) {
            for (second in 5 until 60) {
                val shift = ((second - 5) % 5) + 1
                rows.add(row(rowid++, baseTs + minute * 60 + second - shift, 1000))
            }
        }

        val result = LiveRrDuplicateRepair.classify(rows)

        // Rowids 1..900 are exactly the live rows of minutes 0..14 (60 rows each, assigned first).
        assertEquals((1L..900L).toList(), result)
    }

    /** (b) A live beat establishes the frontier, then a disconnect/reconnect delivers a historical dump
     *  whose ts keeps climbing PAST that frontier (a real gap, not a re-delivery) - every one of those
     *  rows is classified LIVE (ts never falls behind frontier - LAG), so no minute ever has both a
     *  HISTORY and a LIVE copy, and nothing is deleted. */
    @Test
    fun historyOnlyOffloadAfterADisconnectDeletesNothing() {
        val rows = mutableListOf<LiveRrDuplicateRepair.RrRow>()
        rows.add(row(1, baseTs, 950))
        for (i in 0 until 1000) {
            rows.add(row((i + 2).toLong(), baseTs + 1 + i, 950))
        }

        val result = LiveRrDuplicateRepair.classify(rows)

        assertTrue(result.isEmpty())
    }

    /** (c) A lone, uninterrupted live stream - every row advances the frontier, so nothing is ever
     *  classified HISTORY and nothing is deleted. */
    @Test
    fun liveOnlyDeletesNothing() {
        val rows = (0 until 200).map { row((it + 1).toLong(), baseTs + it, 950) }

        val result = LiveRrDuplicateRepair.classify(rows)

        assertTrue(result.isEmpty())
    }

    /** (d) A minute whose combined content clears the 90s "doubled" bar, but whose HISTORY share alone is
     *  under the 30s trust floor, is left alone - the guard exists precisely so a minute that is merely
     *  busy (not doubled) is never touched. */
    @Test
    fun doubledMinuteWithThinHistoryCoverageDeletesNothing() {
        val rows = mutableListOf<LiveRrDuplicateRepair.RrRow>()
        var rowid = 1L
        // 70 live beats packed into minute 0 (66_500ms). ts is non-decreasing (min(i, 59)) so none of
        // these rows can themselves fall behind the frontier by more than LAG and get misclassified.
        repeat(70) { i -> rows.add(row(rowid++, baseTs + minOf(i, 59), 950)) }
        // A far-later live beat that pushes the frontier well past minute 0.
        rows.add(row(rowid++, baseTs + 1000, 950))
        // 25 history beats (25_000ms, under the 30_000ms floor) re-offloaded into minute 0, well behind
        // the frontier the row above just set.
        repeat(25) { rows.add(row(rowid++, baseTs + 10, 1000)) }

        val result = LiveRrDuplicateRepair.classify(rows)

        assertTrue(result.isEmpty())
    }

    /** (e) Page-boundary equivalence: the SAME rows, fed to an [LiveRrDuplicateRepair.Accumulator] as two
     *  pages split at an arbitrary point, must classify identically to feeding them all at once - the
     *  runner pages a device's rows for bounded memory, and this is the property that makes that safe. */
    @Test
    fun feedingAcrossTwoPagesMatchesFeedingOnce() {
        val rows = mutableListOf<LiveRrDuplicateRepair.RrRow>()
        var rowid = 1L
        for (minute in 0 until 30) {
            for (second in 0 until 60) rows.add(row(rowid++, baseTs + minute * 60 + second, 950))
        }
        for (minute in 0 until 15) {
            for (second in 5 until 60) {
                val shift = ((second - 5) % 5) + 1
                rows.add(row(rowid++, baseTs + minute * 60 + second - shift, 1000))
            }
        }

        val oneShot = LiveRrDuplicateRepair.Accumulator().apply { feed(rows) }.finish()

        for (splitAt in listOf(1, 5, 900, 1799, 1800, rows.size - 1)) {
            val acc = LiveRrDuplicateRepair.Accumulator()
            acc.feed(rows.subList(0, splitAt))
            acc.feed(rows.subList(splitAt, rows.size))
            val paged = acc.finish()
            assertEquals("split at $splitAt", oneShot, paged)
        }
    }
}
