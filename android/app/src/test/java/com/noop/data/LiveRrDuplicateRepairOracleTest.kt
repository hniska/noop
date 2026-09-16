package com.noop.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * #1118 cross-platform ORACLE parity check (CLAUDE.md: "verify byte-identical by oracle, not by eye").
 * [Rng]/[generateRows]/[fnv1a64] are the Kotlin twin of Swift `LiveRRDuplicateRepairOracle`; the expected
 * literals below were produced by compiling the Swift twin standalone
 * (`swiftc -O LiveRRDuplicateRepair.swift main.swift -o t && ./t`) and pasted here VERBATIM from that run's
 * stdout, per CLAUDE.md. The matching assertion lives on the Swift side too
 * (`LiveRRDuplicateRepairOracleTests`), so a Kotlin-only pass can never hide the two drifting apart.
 */
class LiveRrDuplicateRepairOracleTest {

    /** xorshift64: three shifts, pure bitwise - identical across Kotlin [ULong] and Swift `UInt64` given
     *  the same seed, since neither this file nor the classifier does any wrapping arithmetic (only
     *  shifts/xor) that could differ between a signed and unsigned 64-bit representation. */
    private class Rng(seed: ULong) {
        private var state: ULong = seed
        fun next(): ULong {
            state = state xor (state shl 13)
            state = state xor (state shr 7)
            state = state xor (state shl 17)
            return state
        }
    }

    private val baseTs = 1_700_000_000L

    /** Twin of Swift `LiveRRDuplicateRepairOracle.generateRows` - same 3-calls-per-row RNG draw order
     *  (pick, then live-step or history-offset, then rrMs), so the two platforms draw identically. */
    private fun generateRows(count: Int, seed: ULong): List<LiveRrDuplicateRepair.RrRow> {
        val rng = Rng(seed)
        var ts = baseTs
        var frontierApprox = baseTs
        val rows = ArrayList<LiveRrDuplicateRepair.RrRow>(count)
        for (i in 0 until count) {
            val pick = (rng.next() % 100u).toLong()
            if (pick < 65) {
                ts += (rng.next() % 3u).toLong()
                if (ts > frontierApprox) frontierApprox = ts
            } else {
                val back = 15L + (rng.next() % 900u).toLong()
                ts = frontierApprox - back
                if (ts < baseTs) ts = baseTs
            }
            val rrMs = (700 + (rng.next() % 400u).toLong()).toInt()
            rows.add(LiveRrDuplicateRepair.RrRow(rowid = (i + 1).toLong(), ts = ts, rrMs = rrMs))
        }
        return rows
    }

    /** 64-bit FNV-1a over [s]'s UTF-16 code units - the canonical cross-platform hash CLAUDE.md's parity
     *  rule prescribes. A `Char` in a Kotlin [String] IS a UTF-16 code unit, matching Swift's `s.utf16`. */
    private fun fnv1a64(s: String): ULong {
        var h = 0xcbf29ce484222325UL
        for (c in s) {
            h = (h xor c.code.toULong()) * 0x100000001b3UL
        }
        return h
    }

    private fun runOracle(count: Int, seed: ULong): Pair<Int, ULong> {
        val rows = generateRows(count, seed)
        val deleted = LiveRrDuplicateRepair.classify(rows)
        val joined = deleted.joinToString(",")
        return deleted.size to fnv1a64(joined)
    }

    @Test
    fun `20000-row dataset matches the Swift standalone oracle run`() {
        val (deletedCount, checksum) = runOracle(count = 20_000, seed = 0xA5A5A5A5A5A5A5A5UL)
        // Verbatim from: swiftc -O LiveRRDuplicateRepair.swift main.swift -o t && ./t
        // -> count=20000 seed=11936128518282651045 deleted=1810 checksum=7716477859209874136
        assertEquals(1810, deletedCount)
        assertEquals(7716477859209874136UL, checksum)
    }

    @Test
    fun `small datasets with no doubled minute also match the Swift oracle`() {
        val (c1, h1) = runOracle(count = 1000, seed = 1UL)
        // -> count=1000 seed=1 deleted=0 checksum=14695981039346656037
        assertEquals(0, c1)
        assertEquals(14695981039346656037UL, h1)

        val (c2, h2) = runOracle(count = 1, seed = 42UL)
        // -> count=1 seed=42 deleted=0 checksum=14695981039346656037
        assertEquals(0, c2)
        assertEquals(14695981039346656037UL, h2)
    }
}
