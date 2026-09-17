import XCTest
import SwiftUI
@testable import StrandDesign

/// The brand sleep ramps (#1290) shipped FLAT — one hex for both schemes — because both source apps are
/// dark-tuned. Measured against the card they are actually drawn on that is fine in dark and broken in
/// light: the Oura `awake` cream sits at 1.28:1 on #FFFFFF, i.e. not drawn, and awake was 64% of one real
/// ring night's chart. The light variants added here are DERIVED, and these tests pin the three properties
/// that make the derivation defensible — because "it looks fine on my phone" is exactly how the flat ramp
/// shipped in the first place.
///
/// The obvious alternative is clamping each band to 3:1 on its own, and it is a trap worth remembering:
/// it drives Oura `rem` to #1E9EDD and `light` to #239FD5, **1.00:1 apart** — two adjacent stages rendered
/// the same colour. A uniform per-ramp lightness scale is used instead. Twin: `BrandSleepRampTest` (Android).
final class BrandSleepRampTests: XCTestCase {

    /// `NoopVisualStyle.surface` — the card the stepped hypnogram is drawn on (ChartCard → NoopCard).
    private let lightSurface = "#FFFFFF"
    private let darkSurface  = "#2A2C34"

    private typealias Ramp = [(light: String, dark: String)]
    private var ramps: [(name: String, ramp: Ramp)] {
        [("Oura/Ribbon", StrandPalette.BrandSleepRamp.oura),
         ("Garmin/Filled", StrandPalette.BrandSleepRamp.garmin)]
    }

    // MARK: WCAG relative luminance / contrast, on the hex strings (a dynamic Color cannot be read back)

    private func luminance(_ hex: String) -> Double {
        let c = Color.sRGBComponents(hex: hex)
        func lin(_ v: Double) -> Double { v <= 0.04045 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4) }
        return 0.2126 * lin(c.r) + 0.7152 * lin(c.g) + 0.0722 * lin(c.b)
    }

    private func contrast(_ a: String, _ b: String) -> Double {
        let (hi, lo) = { (x: Double, y: Double) in x > y ? (x, y) : (y, x) }(luminance(a), luminance(b))
        return (hi + 0.05) / (lo + 0.05)
    }

    /// Sanity-check the metric itself before trusting the assertions built on it.
    func testContrastMetricMatchesKnownValues() {
        XCTAssertEqual(contrast("#FFFFFF", "#000000"), 21.0, accuracy: 0.01)
        XCTAssertEqual(contrast("#FFFFFF", "#FFFFFF"), 1.0, accuracy: 0.001)
        // The defect this whole change exists for, stated as a number.
        XCTAssertEqual(contrast("#EAE3D3", "#FFFFFF"), 1.28, accuracy: 0.01)
    }

    // MARK: The three properties

    /// THE ONE THAT MATTERS: every band is actually visible on the light card. 3:1 is the WCAG minimum for
    /// non-text graphics, which is what a stage band is.
    func testEveryLightBandClearsThreeToOneOnTheLightCard() {
        for (name, ramp) in ramps {
            for (i, pair) in ramp.enumerated() {
                let c = contrast(pair.light, lightSurface)
                XCTAssertGreaterThanOrEqual(
                    c, 3.0,
                    "\(name) band \(i) \(pair.light) is \(String(format: "%.2f", c)):1 on \(lightSurface) — under the 3:1 non-text minimum")
            }
        }
    }

    /// The dark ramp is @ryanbr's and is NOT changed here. Pinned so this file notices if a later light-mode
    /// tweak reaches across and edits it. 2:1 rather than 3:1 because the shipped Oura `deep` is 2.02:1 on
    /// the dark card — a real weak spot, but a pre-existing one and not this change's business.
    func testDarkRampIsUnchangedAndStillClearsTwoToOneOnTheDarkCard() {
        XCTAssertEqual(StrandPalette.BrandSleepRamp.ouraAwake.dark, "#EAE3D3")
        XCTAssertEqual(StrandPalette.BrandSleepRamp.ouraDeep.dark, "#206080")
        XCTAssertEqual(StrandPalette.BrandSleepRamp.garminAwake.dark, "#F26FE8")
        XCTAssertEqual(StrandPalette.BrandSleepRamp.garminDeep.dark, "#2472D8")
        for (name, ramp) in ramps {
            for (i, pair) in ramp.enumerated() {
                let c = contrast(pair.dark, darkSurface)
                XCTAssertGreaterThanOrEqual(
                    c, 2.0,
                    "\(name) band \(i) \(pair.dark) is \(String(format: "%.2f", c)):1 on \(darkSurface)")
            }
        }
    }

    /// A ramp is an ORDERED scale — light-to-dark is what makes it read as one. A per-band clamp destroys
    /// that (see the file header); a uniform lightness scale is monotone, so each ramp's own luminance order
    /// must survive into the light variant.
    func testLightVariantPreservesEachRampsOwnLuminanceOrder() {
        for (name, ramp) in ramps {
            let darkOrder  = ramp.indices.sorted { luminance(ramp[$0].dark)  > luminance(ramp[$1].dark) }
            let lightOrder = ramp.indices.sorted { luminance(ramp[$0].light) > luminance(ramp[$1].light) }
            XCTAssertEqual(lightOrder, darkOrder,
                           "\(name): the light variant reorders the ramp (dark \(darkOrder) vs light \(lightOrder))")
        }
    }

    /// ...and the stages must stay as separable from EACH OTHER as they already were. This is the property
    /// the naive per-band clamp fails: it passes the 3:1 test above while collapsing two stages onto the
    /// same colour.
    ///
    /// Two rules, because either alone has a hole. RELATIVE (no pair loses more than 30% of its separation)
    /// catches a ramp squashed flat — worst observed under the uniform scale is 0.76 (Oura light vs deep),
    /// against 0.42 for the naive clamp. ABSOLUTE (a pair that was distinguishable stays distinguishable)
    /// catches a single pair collapsing while the rest of the ramp looks healthy, which is exactly the naive
    /// clamp's Oura `rem` vs `light`: 1.47 → 1.00. The 1.20 floor is grandfathered against the SHIPPED dark
    /// ramp, so pairs that are already luminance-close there (Garmin awake vs light, 1.02:1 — magenta vs
    /// blue, separated by hue not lightness) are not held to a bar the original never met.
    func testLightVariantDoesNotWorsenSeparationBetweenStages() {
        let collapseFloor = 1.20
        for (name, ramp) in ramps {
            for i in ramp.indices {
                for j in ramp.indices where j > i {
                    let dark  = contrast(ramp[i].dark,  ramp[j].dark)
                    let light = contrast(ramp[i].light, ramp[j].light)
                    XCTAssertGreaterThanOrEqual(
                        light / dark, 0.70,
                        "\(name) \(i) vs \(j): separation drops \(String(format: "%.2f", dark)) → \(String(format: "%.2f", light))")
                    if dark >= collapseFloor {
                        XCTAssertGreaterThanOrEqual(
                            light, collapseFloor,
                            "\(name) \(i) vs \(j): a pair that was separable in dark (\(String(format: "%.2f", dark))) collapses in light (\(String(format: "%.2f", light)))")
                    }
                }
            }
        }
    }

    /// The trap, pinned as a value so it cannot be re-derived by accident: clamping each band to 3:1 on its
    /// own gives Oura `rem` #1E9EDD and `light` #239FD5, which are the same colour to the eye. If a future
    /// change adopts a per-band clamp, the test above fails — this one says why in one line.
    func testNaivePerBandClampWouldCollapseTwoOuraStages() {
        XCTAssertEqual(contrast("#1E9EDD", "#239FD5"), 1.00, accuracy: 0.02)
        XCTAssertGreaterThan(contrast(StrandPalette.BrandSleepRamp.ouraREM.light,
                                      StrandPalette.BrandSleepRamp.ouraLight.light), 1.20)
    }

    /// The eight light hexes, pinned literally. They are the byte-identical contract with the Kotlin twin,
    /// and a silent edit on one platform is exactly the divergence the parity rule exists to stop.
    func testLightHexesArePinnedForKotlinParity() {
        XCTAssertEqual(StrandPalette.BrandSleepRamp.oura.map(\.light),
                       ["#AD9153", "#1A8AC2", "#176B8E", "#12374A"])
        XCTAssertEqual(StrandPalette.BrandSleepRamp.garmin.map(\.light),
                       ["#EF52E3", "#A838E9", "#3099F0", "#2168C5"])
    }

    // MARK: Perceptual separation (CIE76 ΔE in CIELAB, sRGB D65) — every stage pair must read as different

    /// CIE76 ΔE: Euclidean distance between two colours in CIELAB, the metric WCAG contrast (luminance-only)
    /// cannot substitute for — two hues at the same lightness (Garmin's original `awake`/`rem`, both ~305°
    /// magenta) can pass a contrast-ratio bar while looking like the same colour, which is exactly the bug
    /// this pins against. D65 white point, matching sRGB. Twin: `BrandSleepRampTest.deltaE` (Android) —
    /// values must match to pin identical fix hexes cross-platform.
    private func labF(_ t: Double) -> Double {
        let d = 6.0 / 29.0
        return t > d * d * d ? pow(t, 1.0 / 3.0) : t / (3 * d * d) + 4.0 / 29.0
    }

    private func lab(_ hex: String) -> (L: Double, a: Double, b: Double) {
        let c = Color.sRGBComponents(hex: hex)
        func lin(_ v: Double) -> Double { v <= 0.04045 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4) }
        let (r, g, b) = (lin(c.r), lin(c.g), lin(c.b))
        let x = r * 0.4124564 + g * 0.3575761 + b * 0.1804375
        let y = r * 0.2126729 + g * 0.7151522 + b * 0.0721750
        let z = r * 0.0193339 + g * 0.1191920 + b * 0.9503041
        let (xn, yn, zn) = (0.95047, 1.0, 1.08883)
        let (fx, fy, fz) = (labF(x / xn), labF(y / yn), labF(z / zn))
        return (116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz))
    }

    private func deltaE(_ a: String, _ b: String) -> Double {
        let la = lab(a), lb = lab(b)
        return ((la.L - lb.L) * (la.L - lb.L) + (la.a - lb.a) * (la.a - lb.a) + (la.b - lb.b) * (la.b - lb.b))
            .squareRoot()
    }

    /// Sanity-check the metric before trusting it. CIE76 ΔE 2.3 is the traditionally cited "just noticeable
    /// difference"; 100 is the black/white span.
    func testDeltaEMetricMatchesKnownValues() {
        XCTAssertEqual(deltaE("#FFFFFF", "#FFFFFF"), 0.0, accuracy: 0.01)
        XCTAssertEqual(deltaE("#FFFFFF", "#000000"), 100.0, accuracy: 0.5)
    }

    /// Known PRE-EXISTING gap, not introduced or fixed by this change: Oura's `rem`/`light` are both blues
    /// (hue ~198–200°, separated mainly by lightness) — ΔE ~17, under the 20 bar below. That mirrors the
    /// file-header comment that the Oura ramp is "sampled from the ring's app" (Oura's own chart draws REM
    /// and Light as close shades of blue) and is not the reported bug, which is Garmin's `awake`/`rem`
    /// (both magenta, ΔE as low as 11.4). Left untouched here; pinned at a floor of 15 so a further
    /// regression is still caught without blocking this fix on an unrelated Oura retune.
    private var knownGaps: [(ramp: String, i: Int, j: Int, floor: Double)] {
        [("Oura/Ribbon", 1, 2, 15.0)] // rem vs light
    }

    /// THE PROPERTY: every pair of stages within a ramp must be clearly distinguishable, not merely
    /// contrast-legal — ΔE ≥ 20 (a threshold well above the ~10 "clearly perceptible" mark, so two bands
    /// that are merely different shades of the same colour still fail). This is what the WCAG contrast
    /// tests above cannot catch: Garmin's shipped `awake` (#EF52E3/#F26FE8) and `rem` (#D91EC7/#E22DD0)
    /// both sit around hue 305° and only differ in lightness — good contrast against the card, indistinct
    /// from each other. See `knownGaps` for the one documented, pre-existing exception.
    func testEveryStagePairIsClearlyDistinguishable() {
        let minDeltaE = 20.0
        let stageNames = ["awake", "rem", "light", "deep"]
        for (name, ramp) in ramps {
            for scheme in ["light", "dark"] as [String] {
                let hexes = scheme == "light" ? ramp.map(\.light) : ramp.map(\.dark)
                for i in hexes.indices {
                    for j in hexes.indices where j > i {
                        let de = deltaE(hexes[i], hexes[j])
                        let floor = knownGaps.first { $0.ramp == name && $0.i == i && $0.j == j }?.floor ?? minDeltaE
                        XCTAssertGreaterThanOrEqual(
                            de, floor,
                            "\(name) \(scheme): \(stageNames[i]) \(hexes[i]) vs \(stageNames[j]) \(hexes[j]) is ΔE \(String(format: "%.2f", de)) — under \(floor)")
                    }
                }
            }
        }
    }
}
