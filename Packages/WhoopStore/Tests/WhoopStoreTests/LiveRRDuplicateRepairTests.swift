import XCTest
@testable import WhoopStore

/// #1118: pure-classifier tests for `LiveRRDuplicateRepair`, synthetic (no DB). Mirrors the scenarios the
/// Python prototype validated against the real phone DB: interleaved live+history doubles a minute's
/// coverage and only the LIVE copy is chosen for deletion; a lone live stream or a lone (post-disconnect)
/// historical dump is never touched; a doubled minute whose HISTORY coverage is too thin to trust is left
/// alone; and paging the same rows across two `feed()` calls agrees with feeding them in one call. Twin
/// of Kotlin `LiveRrDuplicateRepairTest`.
final class LiveRRDuplicateRepairTests: XCTestCase {
    // A clean multiple of 60 so minute math in assertions is exact.
    private let baseTs: Int64 = 28_333_333 * 60

    private func row(_ rowid: Int64, _ ts: Int64, _ rrMs: Int64) -> LiveRRDuplicateRepair.RRRow {
        LiveRRDuplicateRepair.RRRow(rowid: rowid, ts: ts, rrMs: rrMs)
    }

    /// (a) 30 minutes of live beats (~950ms, ~1/s), with a historical re-offload of the first 15
    /// minutes' beats (correct 1000ms value) landing LATER (higher rowid, so it lags behind the already-
    /// advanced live frontier). Expect exactly the live rows of the doubled first 15 minutes deleted; the
    /// live-only back 15 minutes are untouched.
    func testInterleavedLiveAndHistoryDeletesOnlyTheDoubledMinutesLiveRows() {
        var rows: [LiveRRDuplicateRepair.RRRow] = []
        var rowid: Int64 = 1
        for minute in 0..<30 {
            for second in 0..<60 {
                rows.append(row(rowid, baseTs + Int64(minute * 60 + second), 950))
                rowid += 1
            }
        }
        for minute in 0..<15 {
            for second in 5..<60 {
                let shift = Int64((second - 5) % 5 + 1)
                rows.append(row(rowid, baseTs + Int64(minute * 60 + second) - shift, 1000))
                rowid += 1
            }
        }

        let result = LiveRRDuplicateRepair.classify(rows)

        XCTAssertEqual(result, Array(Int64(1)...Int64(900)))
    }

    /// (b) A live beat establishes the frontier, then a disconnect/reconnect delivers a historical dump
    /// whose ts keeps climbing PAST that frontier (a real gap, not a re-delivery) - every one of those
    /// rows is classified LIVE (ts never falls behind frontier - LAG), so no minute ever has both a
    /// HISTORY and a LIVE copy, and nothing is deleted.
    func testHistoryOnlyOffloadAfterADisconnectDeletesNothing() {
        var rows: [LiveRRDuplicateRepair.RRRow] = [row(1, baseTs, 950)]
        for i in 0..<1000 {
            rows.append(row(Int64(i + 2), baseTs + 1 + Int64(i), 950))
        }

        let result = LiveRRDuplicateRepair.classify(rows)

        XCTAssertTrue(result.isEmpty)
    }

    /// (c) A lone, uninterrupted live stream - every row advances the frontier, so nothing is ever
    /// classified HISTORY and nothing is deleted.
    func testLiveOnlyDeletesNothing() {
        let rows = (0..<200).map { row(Int64($0 + 1), baseTs + Int64($0), 950) }

        let result = LiveRRDuplicateRepair.classify(rows)

        XCTAssertTrue(result.isEmpty)
    }

    /// (d) A minute whose combined content clears the 90s "doubled" bar, but whose HISTORY share alone is
    /// under the 30s trust floor, is left alone - the guard exists precisely so a minute that is merely
    /// busy (not doubled) is never touched.
    func testDoubledMinuteWithThinHistoryCoverageDeletesNothing() {
        var rows: [LiveRRDuplicateRepair.RRRow] = []
        var rowid: Int64 = 1
        // 70 live beats packed into minute 0 (66_500ms). ts is non-decreasing (min(i, 59)) so none of
        // these rows can themselves fall behind the frontier by more than LAG and get misclassified.
        for i in 0..<70 {
            rows.append(row(rowid, baseTs + Int64(min(i, 59)), 950))
            rowid += 1
        }
        // A far-later live beat that pushes the frontier well past minute 0.
        rows.append(row(rowid, baseTs + 1000, 950))
        rowid += 1
        // 25 history beats (25_000ms, under the 30_000ms floor) re-offloaded into minute 0, well behind
        // the frontier the row above just set.
        for _ in 0..<25 {
            rows.append(row(rowid, baseTs + 10, 1000))
            rowid += 1
        }

        let result = LiveRRDuplicateRepair.classify(rows)

        XCTAssertTrue(result.isEmpty)
    }

    /// (e) Page-boundary equivalence: the SAME rows, fed to a `LiveRRDuplicateRepair.Accumulator` as two
    /// pages split at an arbitrary point, must classify identically to feeding them all at once - the
    /// runner pages a device's rows for bounded memory, and this is the property that makes that safe.
    func testFeedingAcrossTwoPagesMatchesFeedingOnce() {
        var rows: [LiveRRDuplicateRepair.RRRow] = []
        var rowid: Int64 = 1
        for minute in 0..<30 {
            for second in 0..<60 {
                rows.append(row(rowid, baseTs + Int64(minute * 60 + second), 950))
                rowid += 1
            }
        }
        for minute in 0..<15 {
            for second in 5..<60 {
                let shift = Int64((second - 5) % 5 + 1)
                rows.append(row(rowid, baseTs + Int64(minute * 60 + second) - shift, 1000))
                rowid += 1
            }
        }

        let oneShotAcc = LiveRRDuplicateRepair.Accumulator()
        oneShotAcc.feed(rows)
        let oneShot = oneShotAcc.finish()

        for splitAt in [1, 5, 900, 1799, 1800, rows.count - 1] {
            let acc = LiveRRDuplicateRepair.Accumulator()
            acc.feed(Array(rows[0..<splitAt]))
            acc.feed(Array(rows[splitAt...]))
            let paged = acc.finish()
            XCTAssertEqual(oneShot, paged, "split at \(splitAt)")
        }
    }
}
