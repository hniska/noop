package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Own-build Today: Charge, Effort and Rest already show in the hero, and Blood Oxygen is not wanted, so a
 * fresh (or reset) Key Metrics layout leaves those four tiles out. The editor still offers them. Twin of
 * the Swift `KeyMetricPrefsDecodeTests` default-order tests.
 */
class KeyMetricDefaultOrderTest {

    @Test
    fun defaultOrder_leavesOutHeroScoresAndBloodOxygen() {
        assertEquals(
            listOf(
                KeyMetric.HRV, KeyMetric.RESTING_HR, KeyMetric.RESPIRATORY,
                KeyMetric.STEPS, KeyMetric.WEIGHT, KeyMetric.CALORIES,
            ),
            KeyMetric.defaultOrder,
        )
        assertEquals(KeyMetric.defaultOrder, KeyMetricPrefs.decodeEnabled(""))
        assertEquals(KeyMetric.defaultOrder, KeyMetricPrefs.decodeEnabled(null))
    }

    @Test
    fun editor_stillOffersEveryTileLeftOutOfTheDefault() {
        assertEquals(
            listOf(
                KeyMetric.CHARGE, KeyMetric.EFFORT, KeyMetric.REST, KeyMetric.HRV, KeyMetric.RESTING_HR,
                KeyMetric.BLOOD_OXYGEN, KeyMetric.RESPIRATORY, KeyMetric.STEPS, KeyMetric.WEIGHT,
                KeyMetric.CALORIES,
            ),
            KeyMetric.canonicalOrder,
        )
        assertTrue(KeyMetric.canonicalOrder.containsAll(KeyMetric.defaultOrder))
    }
}
