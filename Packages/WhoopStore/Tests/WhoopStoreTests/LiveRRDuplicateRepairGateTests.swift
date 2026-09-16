import XCTest
@testable import WhoopStore

/// #1118: the repair must not lose its rescore when the app stops between the delete and the rescore.
/// Twin of Kotlin `LiveRrDuplicateRepairGateTest`.
final class LiveRRDuplicateRepairGateTests: XCTestCase {
    typealias Gate = LiveRRDuplicateRepair.Gate

    func testCleanDatabaseFinishesWithoutRescore() {
        let before = Gate(done: false, rescorePending: false)
        XCTAssertTrue(LiveRRDuplicateRepair.shouldRepair(before))
        XCTAssertTrue(LiveRRDuplicateRepair.beginRepair(before).rescorePending)
        XCTAssertEqual(LiveRRDuplicateRepair.endRepair(before, didChange: false),
                       Gate(done: true, rescorePending: false))
    }

    func testDeletedRowsKeepRescorePendingUntilRescoreRuns() {
        let ended = LiveRRDuplicateRepair.endRepair(Gate(done: false, rescorePending: false), didChange: true)
        XCTAssertEqual(ended, Gate(done: true, rescorePending: true))
        XCTAssertFalse(LiveRRDuplicateRepair.shouldRepair(ended))
        XCTAssertEqual(LiveRRDuplicateRepair.rescoreFinished(ended), Gate(done: true, rescorePending: false))
    }

    /// The regression: rows were deleted, then the app stopped before the rescore. The next launch finds
    /// nothing to delete, and must still rescore.
    func testStopAfterDeleteStillRescoresOnNextLaunch() {
        let persistedAfterStop = LiveRRDuplicateRepair.beginRepair(Gate(done: false, rescorePending: false))
        XCTAssertEqual(LiveRRDuplicateRepair.endRepair(persistedAfterStop, didChange: false),
                       Gate(done: true, rescorePending: true))
    }
}
