package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Own-build Today: Charge, Effort and Rest already show in the hero, and Blood Oxygen is not wanted, so a
 * fresh (or reset) Key Metrics layout leaves those four tiles out. Skin Temp shows after Respiratory. The
 * editor lists every tile. Twin of the Swift `KeyMetricPrefsDecodeTests` default-order tests.
 */
class KeyMetricDefaultOrderTest {

    @Test
    fun defaultOrder_leavesOutHeroScoresAndBloodOxygen_andShowsSkinTemp() {
        assertEquals(
            listOf(
                KeyMetric.HRV, KeyMetric.RESTING_HR, KeyMetric.RESPIRATORY, KeyMetric.SKIN_TEMP,
                KeyMetric.STEPS, KeyMetric.WEIGHT, KeyMetric.CALORIES,
            ),
            KeyMetric.defaultOrder,
        )
        assertEquals(KeyMetric.defaultOrder, KeyMetricPrefs.decodeEnabled(""))
        assertEquals(KeyMetric.defaultOrder, KeyMetricPrefs.decodeEnabled(null))
    }

    @Test
    fun editor_offersEveryTile() {
        assertEquals(
            listOf(
                KeyMetric.CHARGE, KeyMetric.EFFORT, KeyMetric.REST, KeyMetric.HRV, KeyMetric.RESTING_HR,
                KeyMetric.BLOOD_OXYGEN, KeyMetric.RESPIRATORY, KeyMetric.SKIN_TEMP, KeyMetric.STEPS,
                KeyMetric.WEIGHT, KeyMetric.CALORIES,
            ),
            KeyMetric.canonicalOrder,
        )
        assertEquals(KeyMetric.entries.toSet(), KeyMetric.canonicalOrder.toSet())
        assertTrue(KeyMetric.canonicalOrder.containsAll(KeyMetric.defaultOrder))
    }
}
