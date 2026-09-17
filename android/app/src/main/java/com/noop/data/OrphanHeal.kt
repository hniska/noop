package com.noop.data

/**
 * #1303 heal: plan merges that finish an interrupted WHOOP serial adoption. `ble.onSerial` re-keys every
 * device-scoped row from a provisional id onto the strap's stable `whoop-<serial>` id in one transaction
 * ([DeviceRegistry.adoptSerialIdentity]) — but work already in flight when that transaction commits (an
 * analysis/re-score pass, an offload chunk being persisted) can still hold the OLD id and write under it
 * AFTER the re-key, stranding those rows under an id with no registry row (nothing reads them, but a
 * push export would keep sending them).
 *
 * This is the PURE decision half — no database access — so both platforms pin the same cases. Byte-parity
 * twin: Swift `OrphanHeal` (Packages/WhoopStore).
 */
object OrphanHeal {

    /** A registry row's id + status, decoupled from [PairedDeviceRow] so this stays store-free. */
    data class RegistryEntry(val id: String, val status: String)

    /** One planned merge: fold [from]'s stranded rows onto the active pairing [to]. */
    data class Merge(val from: String, val to: String)

    private const val COMPUTED_SUFFIX = "-noop"
    private val WHOOP_PREFIX = "${WhoopSerialIdentity.ID_PREFIX}-" // "whoop-"

    /**
     * [dataDeviceIds] is every deviceId actually present across the device-scoped tables (raw ids, still
     * carrying a `-noop` suffix where present). [registry] is every pairedDevice row (id, status), any
     * status.
     *
     * A base id (its `-noop` suffix stripped, if any) is an ORPHAN when it starts with `whoop-` and has NO
     * registry row at all — a stranded id nothing else references. The merge target is the single `active`
     * `whoop-` pairing; when zero or more than one NON-ARCHIVED `whoop-` pairing exists (no active strap, or
     * a genuine multi-WHOOP install) nothing is emitted — ambiguous is left alone, not guessed at. Never
     * touches `my-whoop`, `oura-*`, `health-connect`, `apple-health`, `noop-*`, or any id outside the
     * `whoop-` namespace. Output is sorted by `from` for determinism.
     */
    fun plan(dataDeviceIds: Set<String>, registry: List<RegistryEntry>): List<Merge> {
        val baseIds = dataDeviceIds.map {
            if (it.endsWith(COMPUTED_SUFFIX)) it.removeSuffix(COMPUTED_SUFFIX) else it
        }.toSet()
        val registryIds = registry.map { it.id }.toSet()
        val orphans = baseIds.filter { it.startsWith(WHOOP_PREFIX) && it !in registryIds }
        if (orphans.isEmpty()) return emptyList()

        val nonArchivedWhoop = registry.filter {
            it.id.startsWith(WHOOP_PREFIX) && it.status != DeviceStatus.archived.name
        }
        val target = nonArchivedWhoop.singleOrNull() ?: return emptyList()
        if (target.status != DeviceStatus.active.name) return emptyList()

        return orphans.filter { it != target.id }
            .sorted()
            .map { Merge(from = it, to = target.id) }
    }
}
