import Foundation

/// A live flush only ever carries roughly the last ~30s of beats, so a row whose `ts` falls more than
/// this far behind the newest live `ts` already seen can only have arrived via the historical
/// re-offload, not a live flush. Stable for LAG 5-45s per the #1118 prototype on the real DB.
private let lagSeconds: Int64 = 15
private let minuteSeconds: Int64 = 60
/// 1.5 * 60_000ms — a minute can only be doubled if its total R-R content overshoots one minute by this
/// much.
private let allThresholdMs: Int64 = 90_000
/// 0.5 * 60_000ms — HISTORY must cover at least half the minute for LIVE to be a re-delivered duplicate
/// rather than a real gap HISTORY happens to touch.
private let historyThresholdMs: Int64 = 30_000

/// PURE classifier for the #1118 one-time repair: a WHOOP 4.0's live standard-profile (0x2A37) R-R was
/// banked TWICE before the ingest fix (`StandardHRMapping.persistsLiveRR`) — once from the live flush
/// (phone-arrival `ts`, value read ~5% low) and again, minutes later, from the historical offload's
/// correct-`ts`/correct-value copy of the SAME beat. The two never collide on the stored primary key, so
/// nightly R-R coverage roughly doubles, which gates HRV/recovery to null
/// (`HrvAnalyzer.successiveDiffIsTrustworthy`). This tells the caller which rowids are the LIVE
/// duplicates to delete, from nothing but each row's `(rowid, ts, rrMs)` in ascending rowid order — no DB
/// access, no allocation beyond the input/output. Twin of Kotlin `LiveRrDuplicateRepair`.
public enum LiveRRDuplicateRepair {
    /// One `rrInterval` row as read for classification. The caller's query is expected to have already
    /// filtered to WHOOP rows (`srcChannel IS NULL`) — Oura rows carry a channel and are never touched.
    public struct RRRow: Equatable {
        public let rowid: Int64
        public let ts: Int64
        public let rrMs: Int64

        public init(rowid: Int64, ts: Int64, rrMs: Int64) {
            self.rowid = rowid
            self.ts = ts
            self.rrMs = rrMs
        }
    }

    /// The rowids to delete, plus the affected-minute span for the caller's diagnostic line and rescore
    /// window. `nil` bounds / zero counts mean nothing qualified.
    public struct ClassifyResult: Equatable {
        public let deletedRowids: [Int64]
        public let minutesAffected: Int
        public let minAffectedTs: Int64?
        public let maxAffectedTs: Int64?

        public init(deletedRowids: [Int64], minutesAffected: Int, minAffectedTs: Int64?, maxAffectedTs: Int64?) {
            self.deletedRowids = deletedRowids
            self.minutesAffected = minutesAffected
            self.minAffectedTs = minAffectedTs
            self.maxAffectedTs = maxAffectedTs
        }
    }

    private final class MinuteAgg {
        var hasLive = false
        var hasHistory = false
        var sumAllMs: Int64 = 0
        var sumHistoryMs: Int64 = 0
        var liveRowids: [Int64] = []
    }

    /// Stateful accumulator so a caller can page through a device's rows (bounded memory) while the
    /// live/history frontier and the per-minute totals carry across page boundaries. Feed pages IN ROWID
    /// ORDER; call `finish()` exactly once, after the last page. Feeding the same rows split across two
    /// (or more) `feed` calls produces the identical `finish()` result as one call with everything —
    /// classification depends only on rowid order, never on where a page boundary happened to fall.
    public final class Accumulator {
        private var frontier: Int64?
        private var minuteOrder: [Int64] = []
        private var minutes: [Int64: MinuteAgg] = [:]

        public init() {}

        public func feed(_ rows: [RRRow]) {
            for row in rows {
                let isHistory: Bool
                if let f = frontier, row.ts < f - lagSeconds {
                    isHistory = true
                } else {
                    isHistory = false
                    frontier = frontier.map { max($0, row.ts) } ?? row.ts
                }
                // ts is documented non-negative, so truncating division equals floor division.
                let minute = row.ts / minuteSeconds
                let agg: MinuteAgg
                if let existing = minutes[minute] {
                    agg = existing
                } else {
                    agg = MinuteAgg()
                    minutes[minute] = agg
                    minuteOrder.append(minute)
                }
                agg.sumAllMs += row.rrMs
                if isHistory {
                    agg.hasHistory = true
                    agg.sumHistoryMs += row.rrMs
                } else {
                    agg.hasLive = true
                    agg.liveRowids.append(row.rowid)
                }
            }
        }

        public func finish() -> ClassifyResult {
            var deleted: [Int64] = []
            var minutesAffected = 0
            var minMinute: Int64?
            var maxMinute: Int64?
            for minute in minuteOrder {
                guard let agg = minutes[minute] else { continue }
                if agg.hasHistory, agg.hasLive,
                   agg.sumAllMs > allThresholdMs,
                   agg.sumHistoryMs >= historyThresholdMs {
                    deleted.append(contentsOf: agg.liveRowids)
                    minutesAffected += 1
                    minMinute = minMinute.map { min($0, minute) } ?? minute
                    maxMinute = maxMinute.map { max($0, minute) } ?? minute
                }
            }
            deleted.sort()
            return ClassifyResult(
                deletedRowids: deleted,
                minutesAffected: minutesAffected,
                minAffectedTs: minMinute.map { $0 * minuteSeconds },
                maxAffectedTs: maxMinute.map { $0 * minuteSeconds + (minuteSeconds - 1) }
            )
        }
    }

    /// Convenience: classify a whole, already rowid-ordered row list in one call.
    public static func classify(_ rows: [RRRow]) -> [Int64] {
        let acc = Accumulator()
        acc.feed(rows)
        return acc.finish().deletedRowids
    }

    /// Persisted one-time gate. `rescorePending` is written BEFORE any delete, so an app stop between
    /// the delete and the rescore still rescores on the next launch. Twin of Kotlin `LiveRrDuplicateRepair.Gate`.
    public struct Gate: Equatable, Sendable {
        public let done: Bool
        public let rescorePending: Bool

        public init(done: Bool, rescorePending: Bool) {
            self.done = done
            self.rescorePending = rescorePending
        }
    }

    public static func shouldRepair(_ gate: Gate) -> Bool { !gate.done }

    /// The state to persist immediately before the repair deletes anything.
    public static func beginRepair(_ gate: Gate) -> Gate { Gate(done: gate.done, rescorePending: true) }

    /// The state after the repair; `before` is the gate as read at launch, before `beginRepair`.
    public static func endRepair(_ before: Gate, didChange: Bool) -> Gate {
        Gate(done: true, rescorePending: before.rescorePending || didChange)
    }

    public static func rescoreFinished(_ gate: Gate) -> Gate { Gate(done: gate.done, rescorePending: false) }
}
