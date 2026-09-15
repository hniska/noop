package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure-logic coverage for the Today section-order persistence (#today-layout): default order, encode/decode
 * round-trip, reorder, and the never-hide "insert missing section at its default position" invariant. No
 * Android context — these are the pure functions the editor + Today render rely on. Mirrors the macOS
 * TodayLayoutPrefs tests.
 */
class TodayLayoutPrefsTest {

    @Test
    fun emptyOrUnset_yieldsDefaultOrder() {
        assertEquals(TodaySection.defaultOrder, TodayLayoutPrefs.decodeOrder(null))
        assertEquals(TodaySection.defaultOrder, TodayLayoutPrefs.decodeOrder(""))
        assertEquals(TodaySection.defaultOrder, TodayLayoutPrefs.decodeOrder("   "))
    }

    /** Own-build Today: last night's sleep first, then today's activities, then the quick extras. The
     *  Charge/Effort/Rest hero moves down (not hidden). Twin of the Swift test. */
    @Test
    fun defaultOrder_leadsWithLastNightThenActivities() {
        assertEquals(
            listOf(
                TodaySection.LAST_NIGHT, TodaySection.WORKOUTS, TodaySection.KEY_METRICS,
                TodaySection.RECOVERY_VITALS, TodaySection.HEART_RATE, TodaySection.HERO,
                TodaySection.SYNTHESIS, TodaySection.LIVE_SESSION, TodaySection.YOUR_CARDS,
                TodaySection.MENSTRUAL_CYCLE, TodaySection.JOURNAL, TodaySection.ADDED_CARDS,
            ),
            TodaySection.defaultOrder,
        )
    }

    /** A device that saved the previous full layout gets LAST_NIGHT inserted at the top, not the bottom. */
    @Test
    fun decode_previousFullSavedOrder_getsLastNightAtTheTop() {
        val previous = "hero,liveSession,synthesis,keyMetrics,workouts,heartRate,recoveryVitals,yourCards,menstrualCycle,journal,addedCards"
        assertEquals(TodaySection.LAST_NIGHT, TodayLayoutPrefs.decodeOrder(previous).first())
    }

    @Test
    fun encodeDecode_roundTripsAReorderedList() {
        val reordered = listOf(
            TodaySection.HEART_RATE, TodaySection.HERO, TodaySection.YOUR_CARDS,
            TodaySection.LIVE_SESSION, TodaySection.SYNTHESIS, TodaySection.KEY_METRICS,
            TodaySection.WORKOUTS, TodaySection.RECOVERY_VITALS, TodaySection.JOURNAL,
            TodaySection.MENSTRUAL_CYCLE, TodaySection.ADDED_CARDS, TodaySection.LAST_NIGHT,
        )
        val encoded = TodayLayoutPrefs.encode(reordered)
        assertEquals(
            "heartRate,hero,yourCards,liveSession,synthesis,keyMetrics,workouts,recoveryVitals,journal,menstrualCycle,addedCards,lastNight",
            encoded,
        )
        assertEquals(reordered, TodayLayoutPrefs.decodeOrder(encoded))
    }

    /** The v1 upgrade path: an order saved by the FIRST cut (6 sections) back-fills every missing section
     *  before the first saved section that follows it in the default order. */
    @Test
    fun decode_savedOrderFromFirstCut_insertsMissingSectionsAtTheirDefaultPosition() {
        val firstCut = "synthesis,keyMetrics,workouts,heartRate,recoveryVitals,yourCards"
        assertEquals(
            listOf(
                TodaySection.LAST_NIGHT, TodaySection.HERO,
                TodaySection.SYNTHESIS, TodaySection.KEY_METRICS, TodaySection.WORKOUTS,
                TodaySection.HEART_RATE, TodaySection.RECOVERY_VITALS, TodaySection.LIVE_SESSION,
                TodaySection.YOUR_CARDS, TodaySection.MENSTRUAL_CYCLE, TodaySection.JOURNAL,
                TodaySection.ADDED_CARDS,
            ),
            TodayLayoutPrefs.decodeOrder(firstCut),
        )
    }

    @Test
    fun decode_insertsAnyMissingSectionAtItsDefaultPositionRelativeToSaved_neverHides() {
        // A saved order that omits WORKOUTS + YOUR_CARDS (and the newer hero/liveSession) must still
        // surface all of them, each before the first saved section that follows it in the default order.
        val partial = "heartRate,synthesis,keyMetrics,recoveryVitals"
        val decoded = TodayLayoutPrefs.decodeOrder(partial)
        assertEquals(TodaySection.entries.size, decoded.size)
        assertEquals(
            listOf(
                TodaySection.LAST_NIGHT, TodaySection.WORKOUTS, TodaySection.HEART_RATE, TodaySection.HERO,
                TodaySection.SYNTHESIS, TodaySection.KEY_METRICS, TodaySection.RECOVERY_VITALS,
                TodaySection.LIVE_SESSION, TodaySection.YOUR_CARDS, TodaySection.MENSTRUAL_CYCLE,
                TodaySection.JOURNAL, TodaySection.ADDED_CARDS,
            ),
            decoded,
        )
    }

    @Test
    fun decode_dropsUnknownTokensAndCollapsesDuplicates() {
        val messy = "yourCards,BOGUS,yourCards,heartRate, ,heartRate"
        val decoded = TodayLayoutPrefs.decodeOrder(messy)
        assertEquals(TodaySection.entries.size, decoded.size)
        assertEquals(
            listOf(
                TodaySection.LAST_NIGHT, TodaySection.WORKOUTS, TodaySection.KEY_METRICS,
                TodaySection.RECOVERY_VITALS, TodaySection.HERO, TodaySection.SYNTHESIS,
                TodaySection.LIVE_SESSION, TodaySection.YOUR_CARDS, TodaySection.HEART_RATE,
                TodaySection.MENSTRUAL_CYCLE, TodaySection.JOURNAL, TodaySection.ADDED_CARDS,
            ),
            decoded,
        )
    }

    @Test
    fun allJunk_yieldsDefaultOrder() {
        assertEquals(TodaySection.defaultOrder, TodayLayoutPrefs.decodeOrder("nope,,zzz"))
    }

    @Test
    fun hiddenSections_areExplicitReversibleAndDeduplicated() {
        val hidden = TodayLayoutPrefs.decodeHidden("workouts,BOGUS,workouts,journal")
        assertEquals(listOf(TodaySection.WORKOUTS, TodaySection.JOURNAL), hidden)
        assertEquals("workouts,journal", TodayLayoutPrefs.encodeHidden(hidden))
    }

    @Test
    fun visibleOrder_filtersHiddenWithoutChangingSavedOrder() {
        val order = "heartRate,hero,yourCards,liveSession,synthesis,keyMetrics,workouts,recoveryVitals,journal"
        assertEquals(
            listOf(
                TodaySection.LAST_NIGHT,
                TodaySection.HEART_RATE, TodaySection.YOUR_CARDS, TodaySection.LIVE_SESSION,
                TodaySection.SYNTHESIS, TodaySection.KEY_METRICS, TodaySection.RECOVERY_VITALS,
                TodaySection.MENSTRUAL_CYCLE, TodaySection.JOURNAL, TodaySection.ADDED_CARDS,
            ),
            TodayLayoutPrefs.visibleOrder(order, "hero,workouts"),
        )
        assertEquals(TodaySection.entries.size, TodayLayoutPrefs.decodeOrder(order).size)
    }

    @Test
    fun newOrPreviouslyMissingSections_defaultToVisible() {
        val visible = TodayLayoutPrefs.visibleOrder(
            "synthesis,keyMetrics,workouts,heartRate,recoveryVitals,yourCards",
            "workouts",
        )
        assertEquals(true, TodaySection.JOURNAL in visible)
    }

    /** defaultOrder must cover EVERY entry: the never-hide merge sorts by default index, so an entry
     *  missing from the default order could otherwise be dropped or mis-sorted. Twin of the Swift test. */
    @Test
    fun defaultOrderCoversEveryEntry() {
        assertEquals(TodaySection.entries.toSet(), TodaySection.defaultOrder.toSet())
        assertEquals(TodaySection.entries.size, TodaySection.defaultOrder.size)
    }

    @Test
    fun sectionRawKeysAreStableAndUnique() {
        val raws = TodaySection.entries.map { it.raw }
        assertEquals("raw keys must be unique (they're the persisted identity)", raws.size, raws.toSet().size)
        // Pin the exact wire strings — they cross the .noopbak boundary and must match macOS byte-for-byte.
        assertEquals(
            listOf(
                "hero", "liveSession", "synthesis", "keyMetrics",
                "workouts", "heartRate", "recoveryVitals", "yourCards", "menstrualCycle", "journal",
                "addedCards", "lastNight",
            ),
            raws,
        )
    }

    /** The "looks like a workout?" suggestion follows Today's activities (between activities and Key Metrics
     *  on the default order), and falls back to the end when activities is hidden. Twin of the Swift test. */
    @Test
    fun autoWorkoutSuggestion_followsActivitiesOrFallsBackToTheEnd() {
        assertEquals(TodaySection.WORKOUTS, TodayLayoutPrefs.autoWorkoutSuggestionAnchor(TodaySection.defaultOrder))
        assertEquals(
            TodaySection.WORKOUTS,
            TodayLayoutPrefs.autoWorkoutSuggestionAnchor(listOf(TodaySection.HEART_RATE, TodaySection.WORKOUTS)),
        )
        val hidden = TodayLayoutPrefs.visibleOrder(orderRaw = "", hiddenRaw = "workouts")
        assertEquals(null, TodayLayoutPrefs.autoWorkoutSuggestionAnchor(hidden))
        assertEquals(null, TodayLayoutPrefs.autoWorkoutSuggestionAnchor(emptyList()))
    }
}
