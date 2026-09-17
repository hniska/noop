import Foundation

/// #1303 heal: plan merges that finish an interrupted WHOOP serial adoption. `adoptSerialIdentity`
/// re-keys every device-scoped row from a provisional id onto the strap's stable `whoop-<serial>` id in
/// one transaction — but work already in flight when that transaction commits (an analysis/re-score
/// pass, an offload chunk being persisted) can still hold the OLD id and write under it AFTER the
/// re-key, stranding those rows under an id with no registry row (nothing reads them, but a push export
/// would keep sending them).
///
/// This is the PURE decision half — no database access — so both platforms pin the same cases. Kotlin
/// twin: `OrphanHeal` (android/.../data/OrphanHeal.kt).
public enum OrphanHeal {
    /// A registry row's id + status, decoupled from `PairedDevice` so this stays store-free.
    public struct RegistryEntry: Equatable, Sendable {
        public let id: String
        public let status: String
        public init(id: String, status: String) { self.id = id; self.status = status }
    }

    /// One planned merge: fold `from`'s stranded rows onto the active pairing `to`.
    public struct Merge: Equatable, Sendable {
        public let from: String
        public let to: String
        public init(from: String, to: String) { self.from = from; self.to = to }
    }

    private static let computedSuffix = "-noop"
    private static let whoopPrefix = "\(WhoopSerialIdentity.idPrefix)-" // "whoop-"

    /// `dataDeviceIds` is every deviceId actually present across the device-scoped tables (raw ids, still
    /// carrying a `-noop` suffix where present). `registry` is every pairedDevice row (id, status), any
    /// status.
    ///
    /// A base id (its `-noop` suffix stripped, if any) is an ORPHAN when it starts with `whoop-` and has NO
    /// registry row at all — a stranded id nothing else references. The merge target is the single `active`
    /// `whoop-` pairing; when zero or more than one NON-ARCHIVED `whoop-` pairing exists (no active strap,
    /// or a genuine multi-WHOOP install) nothing is emitted — ambiguous is left alone, not guessed at. Never
    /// touches `my-whoop`, `oura-*`, `health-connect`, `apple-health`, `noop-*`, or any id outside the
    /// `whoop-` namespace. Output is sorted by `from` for determinism.
    public static func plan(dataDeviceIds: Set<String>, registry: [RegistryEntry]) -> [Merge] {
        let baseIds = Set(dataDeviceIds.map { id -> String in
            id.hasSuffix(computedSuffix) ? String(id.dropLast(computedSuffix.count)) : id
        })
        let registryIds = Set(registry.map(\.id))
        let orphans = baseIds.filter { $0.hasPrefix(whoopPrefix) && !registryIds.contains($0) }
        guard !orphans.isEmpty else { return [] }

        let nonArchivedWhoop = registry.filter {
            $0.id.hasPrefix(whoopPrefix) && $0.status != DeviceStatus.archived.rawValue
        }
        guard nonArchivedWhoop.count == 1, let target = nonArchivedWhoop.first,
              target.status == DeviceStatus.active.rawValue
        else { return [] }

        return orphans.filter { $0 != target.id }
            .sorted()
            .map { Merge(from: $0, to: target.id) }
    }
}
