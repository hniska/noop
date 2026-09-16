import Foundation
import GRDB

extension WhoopStore {
    /// Per-device outcome of one #1118 repair pass - one entry per device id with at least one WHOOP
    /// (`srcChannel IS NULL`) rrInterval row, whether or not it had anything to delete, so the caller can
    /// log only the ones that changed (a diagnostic may only assert what it attributed - CLAUDE.md).
    public struct DeviceRRDupRepair: Equatable, Sendable {
        public let deviceId: String
        public let rowsScanned: Int
        public let rowsDeleted: Int
        public let minutesAffected: Int
        public let minAffectedTs: Int64?
        public let maxAffectedTs: Int64?

        public init(deviceId: String, rowsScanned: Int, rowsDeleted: Int, minutesAffected: Int,
                    minAffectedTs: Int64?, maxAffectedTs: Int64?) {
            self.deviceId = deviceId
            self.rowsScanned = rowsScanned
            self.rowsDeleted = rowsDeleted
            self.minutesAffected = minutesAffected
            self.minAffectedTs = minAffectedTs
            self.maxAffectedTs = maxAffectedTs
        }
    }

    /// Aggregate outcome of `repairLiveRRDuplicates`. `didChange` is true when anything was deleted for
    /// ANY device - the caller's cue to trigger a single rescore afterward.
    public struct LiveRRDuplicateRepairResult: Equatable, Sendable {
        public let perDevice: [DeviceRRDupRepair]
        public var didChange: Bool { perDevice.contains { $0.rowsDeleted > 0 } }

        public init(perDevice: [DeviceRRDupRepair]) {
            self.perDevice = perDevice
        }
    }

    /// ONE-TIME REPAIR (#1118): purge WHOOP 4.0 live-flush R-R rows the historical offload duplicated,
    /// before the ingest fix stopped banking the live copy (`StandardHRMapping.persistsLiveRR`). Pages
    /// through each device's WHOOP rows (`srcChannel IS NULL`; Oura rows are never scanned) in rowid
    /// order, bounded to `pageSize` rows in memory at a time via `LiveRRDuplicateRepair.Accumulator`,
    /// which classifies live-vs-history across the WHOLE device before anything is deleted. All deletes
    /// for one device run inside a single transaction (one `syncWrite`, GRDB wraps it), chunked to stay
    /// under SQLite's bound-parameter limit; a device whose transaction throws is left untouched for the
    /// next attempt. Idempotent: a re-run finds nothing left to delete. Kotlin twin:
    /// `WhoopRepository.repairLiveRrDuplicates`.
    @discardableResult
    public func repairLiveRRDuplicates(pageSize: Int = 50_000) throws -> LiveRRDuplicateRepairResult {
        let deviceIds: [String] = try syncRead { db in
            try String.fetchAll(
                db, sql: "SELECT DISTINCT deviceId FROM rrInterval WHERE srcChannel IS NULL")
        }
        var perDevice: [DeviceRRDupRepair] = []
        for deviceId in deviceIds {
            let acc = LiveRRDuplicateRepair.Accumulator()
            var afterRowid: Int64 = 0
            var rowsScanned = 0
            while true {
                let page: [LiveRRDuplicateRepair.RRRow] = try syncRead { db in
                    try Row.fetchAll(db, sql: """
                        SELECT rowid, ts, rrMs FROM rrInterval WHERE deviceId = ? AND srcChannel IS NULL
                        AND rowid > ? ORDER BY rowid LIMIT ?
                        """, arguments: [deviceId, afterRowid, pageSize])
                        .map {
                            LiveRRDuplicateRepair.RRRow(
                                rowid: $0["rowid"], ts: $0["ts"], rrMs: $0["rrMs"])
                        }
                }
                if page.isEmpty { break }
                rowsScanned += page.count
                acc.feed(page)
                afterRowid = page[page.count - 1].rowid
                if page.count < pageSize { break }
            }
            let result = acc.finish()
            if !result.deletedRowids.isEmpty {
                try syncWrite { db in
                    var start = 0
                    while start < result.deletedRowids.count {
                        let end = min(start + 900, result.deletedRowids.count)
                        let chunk = Array(result.deletedRowids[start..<end])
                        let placeholders = chunk.map { _ in "?" }.joined(separator: ",")
                        try db.execute(sql: "DELETE FROM rrInterval WHERE rowid IN (\(placeholders))",
                                       arguments: StatementArguments(chunk))
                        start = end
                    }
                }
            }
            perDevice.append(DeviceRRDupRepair(
                deviceId: deviceId,
                rowsScanned: rowsScanned,
                rowsDeleted: result.deletedRowids.count,
                minutesAffected: result.minutesAffected,
                minAffectedTs: result.minAffectedTs,
                maxAffectedTs: result.maxAffectedTs
            ))
        }
        return LiveRRDuplicateRepairResult(perDevice: perDevice)
    }
}
