package com.noop.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [OrphanHeal.plan] contract tests — the PURE decision half of the #1303 heal. Mirrors the Swift
 * `OrphanHealTests` in Packages/WhoopStore with the SAME cases, so both platforms are pinned to
 * identical merge decisions.
 */
class OrphanHealTest {

    private fun entry(id: String, status: DeviceStatus) = OrphanHeal.RegistryEntry(id, status.name)

    /** The phone case (#1303 investigation): a chain of adoptions left rows stranded under a previous
     *  serial id, both bare and under its `-noop` computed sibling, alongside the active strap's own rows
     *  (bare and computed) and unrelated non-WHOOP ids. Exactly one merge onto the active WHOOP. */
    @Test
    fun phoneCaseMergesStrandedIdOntoActiveWhoop() {
        val dataIds = setOf(
            "whoop-5AG0668542", "whoop-5AG0668542-noop",
            "whoop-4C0002505", "whoop-4C0002505-noop",
            "my-whoop-noop", "noop-mood",
        )
        val registry = listOf(
            entry("my-whoop", DeviceStatus.archived),
            entry("whoop-4C0002505", DeviceStatus.active),
        )
        assertEquals(
            listOf(OrphanHeal.Merge("whoop-5AG0668542", "whoop-4C0002505")),
            OrphanHeal.plan(dataIds, registry),
        )
    }

    @Test
    fun orphanPresentOnlyAsComputedSiblingStillMerges() {
        val dataIds = setOf("whoop-5AG0668542-noop", "whoop-4C0002505")
        val registry = listOf(
            entry("my-whoop", DeviceStatus.archived),
            entry("whoop-4C0002505", DeviceStatus.active),
        )
        assertEquals(
            listOf(OrphanHeal.Merge("whoop-5AG0668542", "whoop-4C0002505")),
            OrphanHeal.plan(dataIds, registry),
        )
    }

    @Test
    fun noActiveWhoopEmitsNothing() {
        val dataIds = setOf("whoop-5AG0668542", "whoop-4C0002505")
        val registry = listOf(
            entry("my-whoop", DeviceStatus.archived),
            entry("whoop-4C0002505", DeviceStatus.paired), // paired, not active
        )
        assertEquals(emptyList<OrphanHeal.Merge>(), OrphanHeal.plan(dataIds, registry))
    }

    @Test
    fun twoNonArchivedWhoopPairingsIsAmbiguousEmitsNothing() {
        val dataIds = setOf("whoop-orphan-id", "whoop-active-1", "whoop-paired-1")
        val registry = listOf(
            entry("whoop-active-1", DeviceStatus.active),
            entry("whoop-paired-1", DeviceStatus.paired), // a genuine second WHOOP pairing
        )
        assertEquals(emptyList<OrphanHeal.Merge>(), OrphanHeal.plan(dataIds, registry))
    }

    @Test
    fun nonWhoopIdsAreNeverMerged() {
        val dataIds = setOf("oura-abc123", "health-connect", "apple-health", "noop-mood", "my-whoop")
        val registry = listOf(entry("whoop-4C0002505", DeviceStatus.active))
        assertEquals(emptyList<OrphanHeal.Merge>(), OrphanHeal.plan(dataIds, registry))
    }

    @Test
    fun registeredButArchivedWhoopIdIsNotAnOrphan() {
        // A whoop- id WITH a registry row (even archived) is not a stranded orphan — it's a known past
        // pairing, left untouched deliberately (same scope adoptSerialIdentity already documents).
        val dataIds = setOf("whoop-old-archived", "whoop-4C0002505")
        val registry = listOf(
            entry("whoop-old-archived", DeviceStatus.archived),
            entry("whoop-4C0002505", DeviceStatus.active),
        )
        assertEquals(emptyList<OrphanHeal.Merge>(), OrphanHeal.plan(dataIds, registry))
    }

    @Test
    fun activeIdItselfIsNeverMerged() {
        val dataIds = setOf("whoop-4C0002505", "whoop-4C0002505-noop")
        val registry = listOf(entry("whoop-4C0002505", DeviceStatus.active))
        assertEquals(emptyList<OrphanHeal.Merge>(), OrphanHeal.plan(dataIds, registry))
    }

    @Test
    fun outputIsSortedByFromForDeterminism() {
        val dataIds = setOf("whoop-zzz", "whoop-aaa", "whoop-4C0002505")
        val registry = listOf(entry("whoop-4C0002505", DeviceStatus.active))
        assertEquals(
            listOf(
                OrphanHeal.Merge("whoop-aaa", "whoop-4C0002505"),
                OrphanHeal.Merge("whoop-zzz", "whoop-4C0002505"),
            ),
            OrphanHeal.plan(dataIds, registry),
        )
    }
}
