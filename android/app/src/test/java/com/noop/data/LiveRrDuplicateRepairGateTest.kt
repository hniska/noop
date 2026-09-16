package com.noop.data

import com.noop.data.LiveRrDuplicateRepair.Gate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1118: the repair must not lose its rescore when the app stops between the delete and the rescore. */
class LiveRrDuplicateRepairGateTest {
    @Test
    fun cleanDatabaseFinishesWithoutRescore() {
        val before = Gate(done = false, rescorePending = false)
        assertTrue(LiveRrDuplicateRepair.shouldRepair(before))
        val started = LiveRrDuplicateRepair.beginRepair(before)
        assertTrue(started.rescorePending)
        assertEquals(Gate(done = true, rescorePending = false), LiveRrDuplicateRepair.endRepair(before, didChange = false))
    }

    @Test
    fun deletedRowsKeepRescorePendingUntilRescoreRuns() {
        val before = Gate(done = false, rescorePending = false)
        val ended = LiveRrDuplicateRepair.endRepair(before, didChange = true)
        assertEquals(Gate(done = true, rescorePending = true), ended)
        assertFalse(LiveRrDuplicateRepair.shouldRepair(ended))
        assertEquals(Gate(done = true, rescorePending = false), LiveRrDuplicateRepair.rescoreFinished(ended))
    }

    /** The regression: rows were deleted, then the app stopped before the rescore. The next launch finds
     *  nothing to delete, and must still rescore. */
    @Test
    fun stopAfterDeleteStillRescoresOnNextLaunch() {
        val firstLaunch = Gate(done = false, rescorePending = false)
        val persistedAfterStop = LiveRrDuplicateRepair.beginRepair(firstLaunch)
        val secondLaunch = LiveRrDuplicateRepair.endRepair(persistedAfterStop, didChange = false)
        assertEquals(Gate(done = true, rescorePending = true), secondLaunch)
    }
}
