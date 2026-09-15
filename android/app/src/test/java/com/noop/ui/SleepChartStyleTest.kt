package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the Sleep-chart-style contract (#sleep-chart-style): the raw values and the default. Twin of the Swift
 * `SleepChartStyleTests`, so an unset pref resolves to the same chart on both platforms.
 */
class SleepChartStyleTest {

    @Test
    fun rawValuesMatchTheSwiftContract() {
        assertEquals(
            listOf("classic", "filled", "garminFilled", "ribbon"),
            SleepChartStyle.entries.map { it.raw },
        )
    }

    /** Fill is the default: an unset or unknown value draws the stepped filled hypnogram. A saved choice,
     *  Classic included, is kept. */
    @Test
    fun fromRawIsTolerantAndDefaultsToFilled() {
        assertEquals(SleepChartStyle.FILLED, SleepChartStyle.DEFAULT)
        assertEquals(SleepChartStyle.FILLED, SleepChartStyle.fromRaw(null))
        assertEquals(SleepChartStyle.FILLED, SleepChartStyle.fromRaw(""))
        assertEquals(SleepChartStyle.FILLED, SleepChartStyle.fromRaw("nonsense"))
        assertEquals(SleepChartStyle.CLASSIC, SleepChartStyle.fromRaw("classic"))
        assertEquals(SleepChartStyle.RIBBON, SleepChartStyle.fromRaw("ribbon"))
    }
}
