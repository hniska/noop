import Foundation
import WhoopStore

/// Deterministic pseudo-random dataset generator for the #1118 cross-platform ORACLE parity check
/// (CLAUDE.md: "verify byte-identical by oracle, not by eye"). A fixed-seed xorshift64 PRNG, integer-only,
/// so Swift and Kotlin draw the identical sequence of numbers given the identical seed. Twin of Kotlin
/// `LiveRrDuplicateRepairOracle`. NOT for behavior coverage (see `LiveRRDuplicateRepairTests` for that) -
/// only for proving the two classifiers agree bit-for-bit on a large, non-trivial input.
enum LiveRRDuplicateRepairOracle {
    /// xorshift64: three shifts, pure bitwise, identical across any 64-bit unsigned integer type. Swift
    /// `UInt64` and Kotlin `ULong` both wrap silently on the arithmetic this file uses (none here needs
    /// wrapping - only shifts/xor), so the two are bit-for-bit interchangeable given the same seed.
    final class Rng {
        private var state: UInt64
        init(seed: UInt64) { state = seed }
        func next() -> UInt64 {
            state ^= state << 13
            state ^= state >> 7
            state ^= state << 17
            return state
        }
    }

    static let baseTs: Int64 = 1_700_000_000

    /// Synthesizes `count` rows simulating a device's rrInterval stream: each row is either a small
    /// forward step from the running frontier (live-like) or a jump behind it by [lagSeconds, lagSeconds +
    /// 900) seconds (history-like re-offload), decided by the RNG. rrMs is drawn from [700, 1100). Exactly
    /// 3 `next()` calls per row (pick, then either the live step or the history offset, then rrMs), in
    /// that fixed order, so the two platforms draw identically as long as the loop body matches verbatim.
    static func generateRows(count: Int, seed: UInt64) -> [LiveRRDuplicateRepair.RRRow] {
        let rng = Rng(seed: seed)
        var ts = baseTs
        var frontierApprox = baseTs
        var rows: [LiveRRDuplicateRepair.RRRow] = []
        rows.reserveCapacity(count)
        for i in 0..<count {
            let pick = Int64(rng.next() % 100)
            if pick < 65 {
                ts += Int64(rng.next() % 3)
                if ts > frontierApprox { frontierApprox = ts }
            } else {
                let back = 15 + Int64(rng.next() % 900)
                ts = frontierApprox - back
                if ts < baseTs { ts = baseTs }
            }
            let rrMs = 700 + Int64(rng.next() % 400)
            rows.append(LiveRRDuplicateRepair.RRRow(rowid: Int64(i + 1), ts: ts, rrMs: rrMs))
        }
        return rows
    }

    /// 64-bit FNV-1a over `s`'s UTF-16 code units - the canonical cross-platform hash CLAUDE.md's parity
    /// rule prescribes, matching `AppleHealthImporter.hash64`'s algorithm (not reused directly - that one
    /// is private to its file - but byte-identical in behavior).
    static func fnv1a64(_ s: String) -> UInt64 {
        var h: UInt64 = 0xcbf2_9ce4_8422_2325
        for u in s.utf16 {
            h = (h ^ UInt64(u)) &* 0x0000_0100_0000_01b3
        }
        return h
    }

    /// Runs the oracle: generate, classify, and print `count=<n> checksum=<hex>` - the literal a Kotlin
    /// test pastes as its expected value.
    static func run(count: Int, seed: UInt64) -> (count: Int, checksum: UInt64) {
        let rows = generateRows(count: count, seed: seed)
        let deleted = LiveRRDuplicateRepair.classify(rows)
        let joined = deleted.map(String.init).joined(separator: ",")
        return (deleted.count, fnv1a64(joined))
    }
}
