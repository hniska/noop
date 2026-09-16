package com.noop.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/**
 * #1118 runner test: [WhoopRepository.repairLiveRrDuplicates] end to end against a fake, in-memory
 * `rrInterval` table stubbed through a Proxy [WhoopDao] (this environment has no Room/Robolectric - see
 * [HrFingerprintTest] for the same pattern). Proves the paged scan (deliberately small `pageSize`, so a
 * device's rows span many pages) finds and deletes the same rowids the pure classifier would, leaves
 * other devices/rows untouched, and that a second run is a no-op.
 */
class LiveRrDuplicateRepairRunnerTest {
    private class FakeTable {
        // deviceId -> rows, kept in rowid-ascending insertion order (mirrors a real rowid-ordered scan).
        val rows = LinkedHashMap<String, MutableList<WhoopDao.RrDupScanRow>>()
        private var nextRowid = 1L

        fun insert(deviceId: String, ts: Long, rrMs: Int) {
            rows.getOrPut(deviceId) { mutableListOf() }.add(WhoopDao.RrDupScanRow(nextRowid++, ts, rrMs))
        }
    }

    private fun repo(table: FakeTable): WhoopRepository {
        val dao = Proxy.newProxyInstance(
            WhoopDao::class.java.classLoader,
            arrayOf(WhoopDao::class.java),
        ) { _, method, args ->
            when (method.name) {
                "rrIntervalDeviceIds" -> table.rows.keys.toList()
                "rrDupScanPage" -> {
                    val deviceId = args[0] as String
                    val afterRowid = args[1] as Long
                    val limit = args[2] as Int
                    (table.rows[deviceId] ?: emptyList())
                        .filter { it.rowid > afterRowid }
                        .sortedBy { it.rowid }
                        .take(limit)
                }
                "deleteRrByRowid" -> {
                    @Suppress("UNCHECKED_CAST")
                    val toDelete = (args[0] as List<Long>).toHashSet()
                    var removed = 0
                    for (list in table.rows.values) {
                        val before = list.size
                        list.removeAll { it.rowid in toDelete }
                        removed += before - list.size
                    }
                    removed
                }
                else -> throw UnsupportedOperationException("repairLiveRrDuplicates must not call ${method.name}")
            }
        } as WhoopDao
        return WhoopRepository(dao)
    }

    private val baseTs = 28_333_333L * 60L

    @Test
    fun deletesOnlyTheDoubledDevicesLiveRowsAndIsIdempotent() = runBlocking {
        val table = FakeTable()

        // devA: minute 0 doubled - 95 live beats (non-decreasing ts, packed into minute 0, 90_250ms),
        // a far-later live beat that advances the frontier, then 35 history beats (35_000ms) re-offloaded
        // back into minute 0. Expect exactly the 95 live rowids deleted.
        repeat(95) { i -> table.insert("devA", baseTs + minOf(i, 59), 950) }
        table.insert("devA", baseTs + 1000, 950)
        repeat(35) { table.insert("devA", baseTs + 10, 1000) }

        // devB: a lone live stream - never touched.
        repeat(20) { i -> table.insert("devB", baseTs + i, 950) }

        val devARowsBefore = table.rows.getValue("devA").size
        val devBRowsBefore = table.rows.getValue("devB").size

        val repository = repo(table)
        val result = repository.repairLiveRrDuplicates(pageSize = 7)

        val devA = result.perDevice.single { it.deviceId == "devA" }
        val devB = result.perDevice.single { it.deviceId == "devB" }
        assertEquals(devARowsBefore, devA.rowsScanned)
        assertEquals(95, devA.rowsDeleted)
        assertEquals(1, devA.minutesAffected)
        assertEquals(devBRowsBefore, devB.rowsScanned)
        assertEquals(0, devB.rowsDeleted)
        assertTrue(result.didChange)

        // The 1 padding live beat + 35 history beats survive; devB is untouched.
        assertEquals(36, table.rows.getValue("devA").size)
        assertEquals(devBRowsBefore, table.rows.getValue("devB").size)

        // Second run: the doubled minute's LIVE rows are already gone, so nothing qualifies again.
        val second = repository.repairLiveRrDuplicates(pageSize = 7)
        assertFalse(second.didChange)
        assertEquals(0, second.perDevice.sumOf { it.rowsDeleted })
        assertEquals(36, table.rows.getValue("devA").size)
    }
}
