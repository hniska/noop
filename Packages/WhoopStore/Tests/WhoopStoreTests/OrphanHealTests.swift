import XCTest
@testable import WhoopStore

/// [OrphanHeal.plan] contract tests — the PURE decision half of the #1303 heal. Mirrors the Kotlin
/// `OrphanHealTest` (android/.../data/OrphanHealTest.kt) with the SAME cases, so both platforms are
/// pinned to identical merge decisions.
final class OrphanHealTests: XCTestCase {

    private func entry(_ id: String, _ status: DeviceStatus) -> OrphanHeal.RegistryEntry {
        OrphanHeal.RegistryEntry(id: id, status: status.rawValue)
    }

    /// The phone case (#1303 investigation): a chain of adoptions left rows stranded under a previous
    /// serial id, both bare and under its `-noop` computed sibling, alongside the active strap's own rows
    /// (bare and computed) and unrelated non-WHOOP ids. Exactly one merge onto the active WHOOP.
    func testPhoneCaseMergesStrandedIdOntoActiveWhoop() {
        let dataIds: Set<String> = [
            "whoop-5AG0668542", "whoop-5AG0668542-noop",
            "whoop-4C0002505", "whoop-4C0002505-noop",
            "my-whoop-noop", "noop-mood",
        ]
        let registry = [entry("my-whoop", .archived), entry("whoop-4C0002505", .active)]
        XCTAssertEqual(OrphanHeal.plan(dataDeviceIds: dataIds, registry: registry),
                       [OrphanHeal.Merge(from: "whoop-5AG0668542", to: "whoop-4C0002505")])
    }

    func testOrphanPresentOnlyAsComputedSiblingStillMerges() {
        let dataIds: Set<String> = ["whoop-5AG0668542-noop", "whoop-4C0002505"]
        let registry = [entry("my-whoop", .archived), entry("whoop-4C0002505", .active)]
        XCTAssertEqual(OrphanHeal.plan(dataDeviceIds: dataIds, registry: registry),
                       [OrphanHeal.Merge(from: "whoop-5AG0668542", to: "whoop-4C0002505")])
    }

    func testNoActiveWhoopEmitsNothing() {
        let dataIds: Set<String> = ["whoop-5AG0668542", "whoop-4C0002505"]
        let registry = [entry("my-whoop", .archived), entry("whoop-4C0002505", .paired)] // paired, not active
        XCTAssertEqual(OrphanHeal.plan(dataDeviceIds: dataIds, registry: registry), [])
    }

    func testTwoNonArchivedWhoopPairingsIsAmbiguousEmitsNothing() {
        let dataIds: Set<String> = ["whoop-orphan-id", "whoop-active-1", "whoop-paired-1"]
        let registry = [entry("whoop-active-1", .active), entry("whoop-paired-1", .paired)] // a real second WHOOP
        XCTAssertEqual(OrphanHeal.plan(dataDeviceIds: dataIds, registry: registry), [])
    }

    func testNonWhoopIdsAreNeverMerged() {
        let dataIds: Set<String> = ["oura-abc123", "health-connect", "apple-health", "noop-mood", "my-whoop"]
        let registry = [entry("whoop-4C0002505", .active)]
        XCTAssertEqual(OrphanHeal.plan(dataDeviceIds: dataIds, registry: registry), [])
    }

    /// A whoop- id WITH a registry row (even archived) is not a stranded orphan — a known past pairing,
    /// left untouched deliberately (same scope adoptSerialIdentity already documents).
    func testRegisteredButArchivedWhoopIdIsNotAnOrphan() {
        let dataIds: Set<String> = ["whoop-old-archived", "whoop-4C0002505"]
        let registry = [entry("whoop-old-archived", .archived), entry("whoop-4C0002505", .active)]
        XCTAssertEqual(OrphanHeal.plan(dataDeviceIds: dataIds, registry: registry), [])
    }

    func testActiveIdItselfIsNeverMerged() {
        let dataIds: Set<String> = ["whoop-4C0002505", "whoop-4C0002505-noop"]
        let registry = [entry("whoop-4C0002505", .active)]
        XCTAssertEqual(OrphanHeal.plan(dataDeviceIds: dataIds, registry: registry), [])
    }

    func testOutputIsSortedByFromForDeterminism() {
        let dataIds: Set<String> = ["whoop-zzz", "whoop-aaa", "whoop-4C0002505"]
        let registry = [entry("whoop-4C0002505", .active)]
        XCTAssertEqual(OrphanHeal.plan(dataDeviceIds: dataIds, registry: registry), [
            OrphanHeal.Merge(from: "whoop-aaa", to: "whoop-4C0002505"),
            OrphanHeal.Merge(from: "whoop-zzz", to: "whoop-4C0002505"),
        ])
    }
}
