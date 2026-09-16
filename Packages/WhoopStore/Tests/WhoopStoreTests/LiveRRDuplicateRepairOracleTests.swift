import XCTest
import WhoopStore

/// #1118 cross-platform ORACLE parity check (CLAUDE.md: "verify byte-identical by oracle, not by eye").
/// Pins `LiveRRDuplicateRepairOracle`'s output to the SAME literals pasted into the Kotlin twin
/// (`LiveRrDuplicateRepairOracleTest`), produced by the standalone `swiftc -O LiveRRDuplicateRepair.swift
/// main.swift -o t && ./t` run this test's own numbers come from - so a change to either platform's
/// classifier that breaks parity fails on ITS OWN side, not just the other one.
final class LiveRRDuplicateRepairOracleTests: XCTestCase {
    func test20000RowDatasetMatchesTheRecordedChecksum() {
        let result = LiveRRDuplicateRepairOracle.run(count: 20_000, seed: 0xA5A5_A5A5_A5A5_A5A5)
        XCTAssertEqual(result.count, 1810)
        XCTAssertEqual(result.checksum, 7_716_477_859_209_874_136)
    }

    func testSmallDatasetsWithNoDoubledMinuteAlsoMatch() {
        let r1 = LiveRRDuplicateRepairOracle.run(count: 1000, seed: 1)
        XCTAssertEqual(r1.count, 0)
        XCTAssertEqual(r1.checksum, 14_695_981_039_346_656_037)

        let r2 = LiveRRDuplicateRepairOracle.run(count: 1, seed: 42)
        XCTAssertEqual(r2.count, 0)
        XCTAssertEqual(r2.checksum, 14_695_981_039_346_656_037)
    }
}
