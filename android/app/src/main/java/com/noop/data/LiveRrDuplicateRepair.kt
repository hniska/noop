package com.noop.data

/**
 * PURE classifier for the #1118 one-time repair: a WHOOP 4.0's live standard-profile (0x2A37) R-R was
 * banked TWICE before the ingest fix (`StandardHrMapping.persistsLiveRr`) - once from the live flush
 * (phone-arrival ts, value read ~5% low) and again, minutes later, from the historical offload's
 * correct-ts/correct-value copy of the SAME beat. The two never collide on the stored primary key, so
 * nightly R-R coverage roughly doubles, which gates HRV/recovery to null
 * (`HrvAnalyzer.successiveDiffIsTrustworthy`). This tells the caller which rowids are the LIVE duplicates
 * to delete, from nothing but each row's (rowid, ts, rrMs) in ascending rowid order - no DB access, no
 * allocation beyond the input/output. Twin of Swift `LiveRRDuplicateRepair`.
 */
object LiveRrDuplicateRepair {
    /** A live flush only ever carries roughly the last ~30s of beats, so a row whose ts falls more than
     *  this far behind the newest live ts already seen can only have arrived via the historical
     *  re-offload, not a live flush. Stable for LAG 5-45s per the #1118 prototype on the real DB. */
    private const val LAG_SECONDS = 15L
    private const val MINUTE_SECONDS = 60L

    /** 1.5 * 60_000ms - a minute can only be doubled if its total R-R content overshoots one minute by
     *  this much. */
    private const val ALL_THRESHOLD_MS = 90_000L

    /** 0.5 * 60_000ms - HISTORY must cover at least half the minute for LIVE to be a re-delivered
     *  duplicate rather than a real gap HISTORY happens to touch. */
    private const val HISTORY_THRESHOLD_MS = 30_000L

    /** One `rrInterval` row as read for classification. The caller's query is expected to have already
     *  filtered to WHOOP rows (`srcChannel IS NULL`) - Oura rows carry a channel and are never touched. */
    data class RrRow(val rowid: Long, val ts: Long, val rrMs: Int)

    /** The rowids to delete, plus the affected-minute span for the caller's diagnostic line and rescore
     *  window. Null bounds / zero counts mean nothing qualified. */
    data class ClassifyResult(
        val deletedRowids: List<Long>,
        val minutesAffected: Int,
        val minAffectedTs: Long?,
        val maxAffectedTs: Long?,
    )

    private class MinuteAgg {
        var hasLive = false
        var hasHistory = false
        var sumAllMs = 0L
        var sumHistoryMs = 0L
        val liveRowids = mutableListOf<Long>()
    }

    /**
     * Stateful accumulator so a caller can page through a device's rows (bounded memory) while the
     * live/history frontier and the per-minute totals carry across page boundaries. Feed pages IN ROWID
     * ORDER; call [finish] exactly once, after the last page. Feeding the same rows split across two (or
     * more) [feed] calls produces the identical [finish] result as one call with everything -
     * classification depends only on rowid order, never on where a page boundary happened to fall.
     */
    class Accumulator {
        private var frontier: Long? = null
        private val minuteOrder = mutableListOf<Long>()
        private val minutes = HashMap<Long, MinuteAgg>()

        fun feed(rows: List<RrRow>) {
            for (row in rows) {
                val f = frontier
                val isHistory = f != null && row.ts < f - LAG_SECONDS
                if (!isHistory) {
                    frontier = if (f == null) row.ts else maxOf(f, row.ts)
                }
                // ts is documented non-negative, so floor division is plain integer division.
                val minute = row.ts / MINUTE_SECONDS
                val agg = minutes.getOrPut(minute) {
                    minuteOrder.add(minute)
                    MinuteAgg()
                }
                agg.sumAllMs += row.rrMs
                if (isHistory) {
                    agg.hasHistory = true
                    agg.sumHistoryMs += row.rrMs
                } else {
                    agg.hasLive = true
                    agg.liveRowids.add(row.rowid)
                }
            }
        }

        fun finish(): ClassifyResult {
            val deleted = mutableListOf<Long>()
            var minutesAffected = 0
            var minMinute: Long? = null
            var maxMinute: Long? = null
            for (minute in minuteOrder) {
                val agg = minutes[minute] ?: continue
                if (agg.hasHistory && agg.hasLive &&
                    agg.sumAllMs > ALL_THRESHOLD_MS &&
                    agg.sumHistoryMs >= HISTORY_THRESHOLD_MS
                ) {
                    deleted.addAll(agg.liveRowids)
                    minutesAffected++
                    minMinute = minMinute?.let { minOf(it, minute) } ?: minute
                    maxMinute = maxMinute?.let { maxOf(it, minute) } ?: minute
                }
            }
            deleted.sort()
            return ClassifyResult(
                deletedRowids = deleted,
                minutesAffected = minutesAffected,
                minAffectedTs = minMinute?.times(MINUTE_SECONDS),
                maxAffectedTs = maxMinute?.let { it * MINUTE_SECONDS + (MINUTE_SECONDS - 1) },
            )
        }
    }

    /** Convenience: classify a whole, already rowid-ordered row list in one call. */
    fun classify(rows: List<RrRow>): List<Long> {
        val acc = Accumulator()
        acc.feed(rows)
        return acc.finish().deletedRowids
    }

    /** Persisted one-time gate. [rescorePending] is written BEFORE any delete, so an app stop between the
     *  delete and the rescore still rescores on the next launch. Twin of Swift `LiveRRDuplicateRepair.Gate`. */
    data class Gate(val done: Boolean, val rescorePending: Boolean)

    fun shouldRepair(gate: Gate): Boolean = !gate.done

    /** The state to persist immediately before the repair deletes anything. */
    fun beginRepair(gate: Gate): Gate = gate.copy(rescorePending = true)

    /** The state after the repair; [before] is the gate as read at launch, before [beginRepair]. */
    fun endRepair(before: Gate, didChange: Boolean): Gate =
        Gate(done = true, rescorePending = before.rescorePending || didChange)

    fun rescoreFinished(gate: Gate): Gate = gate.copy(rescorePending = false)
}
