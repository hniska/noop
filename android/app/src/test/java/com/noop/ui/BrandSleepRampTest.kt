package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * Android twin of the Swift `BrandSleepRampTests`. The brand sleep ramps (#1290) shipped FLAT — one hex for
 * both schemes — because both source apps are dark-tuned. Measured against the card they are drawn on that
 * is fine in dark and broken in light: Oura `awake` cream is 1.28:1 on white, i.e. not drawn, and awake was
 * 64% of one real ring night's chart. These pin the properties that make the derived light variants
 * defensible, and the byte-identical hexes the parity rule requires.
 *
 * The trap worth remembering: clamping each band to 3:1 on its own drives Oura `rem` to #1E9EDD and `light`
 * to #239FD5 — 1.00:1 apart, two adjacent stages the same colour. A uniform per-ramp lightness scale is
 * used instead (Oura x0.575, Garmin x0.912).
 */
class BrandSleepRampTest {

    // Palette.surfaceRaised — the card the stepped hypnogram is drawn on.
    private val lightSurface = 0xFFFFFFFF
    private val darkSurface = 0xFF2A2C34

    private fun luminance(argb: Long): Double {
        fun lin(v: Double) = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        val r = ((argb shr 16) and 0xFF) / 255.0
        val g = ((argb shr 8) and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0
        return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
    }

    private fun contrast(a: Long, b: Long): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private val ramps = listOf(
        Triple("Oura/Ribbon", BrandSleepRamp.ouraLight, BrandSleepRamp.ouraDark),
        Triple("Garmin/Filled", BrandSleepRamp.garminLight, BrandSleepRamp.garminDark),
    )

    /** Sanity-check the metric before trusting anything built on it. */
    @Test
    fun contrastMetricMatchesKnownValues() {
        assertEquals(21.0, contrast(0xFFFFFFFF, 0xFF000000), 0.01)
        assertEquals(1.0, contrast(0xFFFFFFFF, 0xFFFFFFFF), 0.001)
        // The defect this change exists for, stated as a number.
        assertEquals(1.28, contrast(0xFFEAE3D3, 0xFFFFFFFF), 0.01)
    }

    /** THE ONE THAT MATTERS: every band is visible on the light card (3:1 = the WCAG non-text minimum). */
    @Test
    fun everyLightBandClearsThreeToOneOnTheLightCard() {
        for ((name, light, _) in ramps) {
            light.forEachIndexed { i, argb ->
                val c = contrast(argb, lightSurface)
                assertTrue("$name band $i is %.2f:1 on white — under the 3:1 minimum".format(c), c >= 3.0)
            }
        }
    }

    /**
     * The dark ramp is not changed here; pinned so a later light-mode tweak cannot quietly edit it. 2:1
     * rather than 3:1 because the shipped Oura `deep` is 2.02:1 on the dark card — pre-existing, and not
     * this change's business.
     */
    @Test
    fun darkRampIsUnchangedAndStillClearsTwoToOneOnTheDarkCard() {
        assertEquals(listOf(0xFFEAE3D3, 0xFF90D0F0, 0xFF40B0E0, 0xFF206080), BrandSleepRamp.ouraDark)
        // GARMIN_AWAKE/DEEP dark are unchanged; GARMIN_REM dark was retuned (see BrandSleepRamp doc
        // comment) -- this test only pins the untouched values, so it still notices a stray edit to them.
        assertEquals(0xFFF26FE8, BrandSleepRamp.GARMIN_AWAKE_DARK)
        assertEquals(0xFF2472D8, BrandSleepRamp.GARMIN_DEEP_DARK)
        for ((name, _, dark) in ramps) {
            dark.forEachIndexed { i, argb ->
                val c = contrast(argb, darkSurface)
                assertTrue("$name band $i is %.2f:1 on the dark card".format(c), c >= 2.0)
            }
        }
    }

    /** A ramp is an ORDERED scale — a uniform lightness scale is monotone, so the order must survive. */
    @Test
    fun lightVariantPreservesEachRampsOwnLuminanceOrder() {
        for ((name, light, dark) in ramps) {
            val darkOrder = dark.indices.sortedByDescending { luminance(dark[it]) }
            val lightOrder = light.indices.sortedByDescending { luminance(light[it]) }
            assertEquals("$name: the light variant reorders the ramp", darkOrder, lightOrder)
        }
    }

    /**
     * ...and the stages stay as separable from EACH OTHER as they already were — the property the naive
     * per-band clamp fails while still passing the 3:1 test. RELATIVE (no pair loses more than 30%) catches
     * a ramp squashed flat; ABSOLUTE (a pair distinguishable in dark stays distinguishable) catches one pair
     * collapsing while the rest looks healthy. The 1.20 floor is grandfathered against the SHIPPED dark
     * ramp, so pairs already luminance-close there (Garmin awake vs light, 1.02:1 — separated by hue, not
     * lightness) are not held to a bar the original never met.
     */
    @Test
    fun lightVariantDoesNotWorsenSeparationBetweenStages() {
        val collapseFloor = 1.20
        for ((name, light, dark) in ramps) {
            for (i in light.indices) {
                for (j in i + 1 until light.size) {
                    val d = contrast(dark[i], dark[j])
                    val l = contrast(light[i], light[j])
                    assertTrue("$name $i vs $j: separation drops %.2f -> %.2f".format(d, l), l / d >= 0.70)
                    if (d >= collapseFloor) {
                        assertTrue(
                            "$name $i vs $j: separable in dark (%.2f) collapses in light (%.2f)".format(d, l),
                            l >= collapseFloor,
                        )
                    }
                }
            }
        }
    }

    /** The trap, pinned as a value so it cannot be re-derived by accident. */
    @Test
    fun naivePerBandClampWouldCollapseTwoOuraStages() {
        assertEquals(1.00, contrast(0xFF1E9EDD, 0xFF239FD5), 0.02)
        assertTrue(contrast(BrandSleepRamp.OURA_REM_LIGHT, BrandSleepRamp.OURA_LIGHT_LIGHT) > 1.20)
    }

    /** The byte-identical contract with `StrandPalette.BrandSleepRamp` (Swift). */
    @Test
    fun lightHexesArePinnedForSwiftParity() {
        assertEquals(listOf(0xFFAD9153, 0xFF1A8AC2, 0xFF176B8E, 0xFF12374A), BrandSleepRamp.ouraLight)
        assertEquals(listOf(0xFFEF52E3, 0xFFA838E9, 0xFF3099F0, 0xFF2168C5), BrandSleepRamp.garminLight)
    }

    // MARK: Perceptual separation (CIE76 dE in CIELAB, sRGB D65) -- every stage pair must read as different
    //
    // Twin of the Swift `testEveryStagePairIsClearlyDistinguishable` / `deltaE`. CIE76 dE is the metric WCAG
    // contrast (luminance-only) cannot substitute for -- two hues at the same lightness (Garmin's original
    // AWAKE/REM, both ~305deg magenta) can pass a contrast-ratio bar while looking like the same colour,
    // which is exactly the reported bug. D65 white point, matching sRGB.

    private fun labF(t: Double): Double {
        val d = 6.0 / 29.0
        return if (t > d * d * d) Math.cbrt(t) else t / (3 * d * d) + 4.0 / 29.0
    }

    private fun lab(argb: Long): Triple<Double, Double, Double> {
        fun lin(v: Double) = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        val r = lin(((argb shr 16) and 0xFF) / 255.0)
        val g = lin(((argb shr 8) and 0xFF) / 255.0)
        val b = lin((argb and 0xFF) / 255.0)
        val x = r * 0.4124564 + g * 0.3575761 + b * 0.1804375
        val y = r * 0.2126729 + g * 0.7151522 + b * 0.0721750
        val z = r * 0.0193339 + g * 0.1191920 + b * 0.9503041
        val (xn, yn, zn) = Triple(0.95047, 1.0, 1.08883)
        val (fx, fy, fz) = Triple(labF(x / xn), labF(y / yn), labF(z / zn))
        return Triple(116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz))
    }

    private fun deltaE(a: Long, b: Long): Double {
        val (la, aa, ba) = lab(a)
        val (lb, ab, bb) = lab(b)
        return Math.sqrt((la - lb) * (la - lb) + (aa - ab) * (aa - ab) + (ba - bb) * (ba - bb))
    }

    /** Sanity-check the metric. CIE76 dE 2.3 is the traditional "just noticeable difference"; 100 is the
     *  black/white span. */
    @Test
    fun deltaEMetricMatchesKnownValues() {
        assertEquals(0.0, deltaE(0xFFFFFFFF, 0xFFFFFFFF), 0.01)
        assertEquals(100.0, deltaE(0xFFFFFFFF, 0xFF000000), 0.5)
    }

    /**
     * Known PRE-EXISTING gap, not introduced or fixed by this change: Oura's REM/LIGHT are both blues (hue
     * ~198-200deg, separated mainly by lightness) -- dE ~17, under the 20 bar below. That mirrors the
     * SleepStageBreakdownUi.kt header comment that the Oura ramp is "sampled from the ring's app" (Oura's
     * own chart draws REM and Light as close shades of blue) and is not the reported bug, which is Garmin's
     * AWAKE/REM (both magenta, dE as low as 11.4). Left untouched here; pinned at a floor of 15 so a
     * further regression is still caught without blocking this fix on an unrelated Oura retune.
     */
    private data class KnownGap(val ramp: String, val i: Int, val j: Int, val floor: Double)
    private val knownGaps = listOf(KnownGap("Oura/Ribbon", 1, 2, 15.0)) // rem vs light

    /**
     * THE PROPERTY: every pair of stages within a ramp must be clearly distinguishable, not merely
     * contrast-legal -- dE >= 20 (well above the ~10 "clearly perceptible" mark, so two bands that are
     * merely different shades of the same colour still fail). This is what the WCAG contrast tests above
     * cannot catch: Garmin's shipped AWAKE (0xEF52E3/0xF26FE8) and REM (0xD91EC7/0xE22DD0) both sat around
     * hue 305deg and only differed in lightness -- good contrast against the card, indistinct from each
     * other. See [knownGaps] for the one documented, pre-existing exception.
     */
    @Test
    fun everyStagePairIsClearlyDistinguishable() {
        val minDeltaE = 20.0
        val stageNames = listOf("awake", "rem", "light", "deep")
        val allRamps = listOf(
            Triple("Oura/Ribbon", BrandSleepRamp.ouraLight, "light"),
            Triple("Oura/Ribbon", BrandSleepRamp.ouraDark, "dark"),
            Triple("Garmin/Filled", BrandSleepRamp.garminLight, "light"),
            Triple("Garmin/Filled", BrandSleepRamp.garminDark, "dark"),
        )
        for ((name, hexes, scheme) in allRamps) {
            for (i in hexes.indices) {
                for (j in i + 1 until hexes.size) {
                    val de = deltaE(hexes[i], hexes[j])
                    val floor = knownGaps.firstOrNull { it.ramp == name && it.i == i && it.j == j }?.floor
                        ?: minDeltaE
                    assertTrue(
                        "$name $scheme: ${stageNames[i]} vs ${stageNames[j]} is dE %.2f -- under %.1f".format(de, floor),
                        de >= floor,
                    )
                }
            }
        }
    }
}
