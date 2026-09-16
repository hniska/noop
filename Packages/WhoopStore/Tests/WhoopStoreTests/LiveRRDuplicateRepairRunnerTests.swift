import XCTest
@testable import WhoopStore

/// #1118 runner test: `WhoopStore.repairLiveRRDuplicates` end to end against a real in-memory GRDB store.
/// Proves the paged scan (deliberately small `pageSize`, so a device's rows span many pages) finds and
/// deletes the same rowids the pure classifier would, leaves other devices/rows untouched, and that a
/// second run is a no-op. Twin of Kotlin `LiveRrDuplicateRepairRunnerTest`.
final class LiveRRDuplicateRepairRunnerTests: XCTestCase {
    private let baseTs = 28_333_333 * 60

    func testDeletesOnlyTheDoubledDevicesLiveRowsAndIsIdempotent() async throws {
        let store = try await WhoopStore.inMemory()

        // devA: minute 0 doubled - 95 live beats (non-decreasing ts, packed into minute 0, 90_250ms),
        // a far-later live beat that advances the frontier, then 35 history beats (35_000ms) re-offloaded
        // back into minute 0. Expect exactly the 95 live rowids deleted.
        var seq = 0
        for i in 0..<95 {
            try await store.insertRrRowForTest(deviceId: "devA", ts: baseTs + min(i, 59), rrMs: 950, seq: seq)
            seq += 1
        }
        try await store.insertRrRowForTest(deviceId: "devA", ts: baseTs + 1000, rrMs: 950, seq: seq)
        seq += 1
        for _ in 0..<35 {
            try await store.insertRrRowForTest(deviceId: "devA", ts: baseTs + 10, rrMs: 1000, seq: seq)
            seq += 1
        }

        // devB: a lone live stream - never touched.
        var seqB = 0
        for i in 0..<20 {
            try await store.insertRrRowForTest(deviceId: "devB", ts: baseTs + i, rrMs: 950, seq: seqB)
            seqB += 1
        }

        let result = try await store.repairLiveRRDuplicates(pageSize: 7)

        let devA = try XCTUnwrap(result.perDevice.first { $0.deviceId == "devA" })
        let devB = try XCTUnwrap(result.perDevice.first { $0.deviceId == "devB" })
        XCTAssertEqual(devA.rowsScanned, 95 + 1 + 35)
        XCTAssertEqual(devA.rowsDeleted, 95)
        XCTAssertEqual(devA.minutesAffected, 1)
        XCTAssertEqual(devB.rowsScanned, 20)
        XCTAssertEqual(devB.rowsDeleted, 0)
        XCTAssertTrue(result.didChange)

        // The 1 padding live beat + 35 history beats survive; devB is untouched.
        let devARemaining = try await store.rrIntervals(deviceId: "devA", from: 0, to: .max, limit: 1000)
        XCTAssertEqual(devARemaining.count, 36)
        let devBRemaining = try await store.rrIntervals(deviceId: "devB", from: 0, to: .max, limit: 1000)
        XCTAssertEqual(devBRemaining.count, 20)

        // Second run: the doubled minute's LIVE rows are already gone, so nothing qualifies again.
        let second = try await store.repairLiveRRDuplicates(pageSize: 7)
        XCTAssertFalse(second.didChange)
        XCTAssertEqual(second.perDevice.reduce(0) { $0 + $1.rowsDeleted }, 0)
        let devARemainingAfterSecond = try await store.rrIntervals(deviceId: "devA", from: 0, to: .max, limit: 1000)
        XCTAssertEqual(devARemainingAfterSecond.count, 36)
    }
}
