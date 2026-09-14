import XCTest
import WhoopStore
@testable import Strand

/// Own-build Today first page: the compact "Last night" summary and the "Today's activities" list.
/// Twin of the Android `TodayFirstPageLogicTest`.
final class TodayFirstPageTests: XCTestCase {

    private let dayStart = 1_700_000_000

    private func day(sleepMin: Double?, deep: Double? = nil, rem: Double? = nil, light: Double? = nil) -> DailyMetric {
        DailyMetric(day: "2023-11-14", totalSleepMin: sleepMin, efficiency: nil, deepMin: deep, remMin: rem,
                    lightMin: light, disturbances: nil, restingHr: nil, avgHrv: nil, recovery: nil,
                    strain: nil, exerciseCount: nil)
    }

    private func session(_ start: Int, _ end: Int, adjustedStart: Int? = nil) -> CachedSleepSession {
        CachedSleepSession(startTs: start, endTs: end, efficiency: nil, restingHr: nil, avgHrv: nil,
                           stagesJSON: nil, startTsAdjusted: adjustedStart)
    }

    private func workout(_ start: Int, _ sport: String, source: String = "my-whoop") -> WorkoutRow {
        WorkoutRow(startTs: start, endTs: start + 1800, sport: sport, source: source, durationS: 1800,
                   energyKcal: nil, avgHr: nil, maxHr: nil, strain: nil, distanceM: nil,
                   zonesJSON: nil, notes: nil, steps: nil)
    }

    // MARK: Last night

    func testNoSleepAnywhereYieldsNil() {
        XCTAssertNil(LastNightSummary.build(day: nil, sessions: [], dayStart: dayStart, restScore: nil))
        XCTAssertNil(LastNightSummary.build(day: day(sleepMin: nil), sessions: [], dayStart: dayStart, restScore: 80))
    }

    func testPicksTheLongestSessionThatEndsOnTheDayNotANap() {
        let night = session(dayStart - 3600, dayStart + 7 * 3600)          // 8 h, wakes on the day
        let nap = session(dayStart + 14 * 3600, dayStart + 14 * 3600 + 1800) // 30 min nap
        let s = LastNightSummary.build(day: day(sleepMin: 450, deep: 90, rem: 100, light: 230),
                                       sessions: [nap, night], dayStart: dayStart, restScore: 84)
        XCTAssertEqual(s, LastNightSummary(asleepMin: 450, bedTs: dayStart - 3600, wakeTs: dayStart + 7 * 3600,
                                           restPct: 84, deepMin: 90, remMin: 100, lightMin: 230))
    }

    func testBedTimeUsesTheUserAdjustedStart() {
        let night = session(dayStart - 3600, dayStart + 6 * 3600, adjustedStart: dayStart - 1800)
        let s = LastNightSummary.build(day: nil, sessions: [night], dayStart: dayStart, restScore: nil)
        XCTAssertEqual(s?.bedTs, dayStart - 1800)
        // No daily row: asleep time falls back to the session span (6.5 h).
        XCTAssertEqual(s?.asleepMin, 390)
    }

    func testSessionThatEndedBeforeTheDayIsIgnored() {
        let previousNight = session(dayStart - 30 * 3600, dayStart - 22 * 3600)
        XCTAssertNil(LastNightSummary.build(day: nil, sessions: [previousNight], dayStart: dayStart, restScore: nil))
    }

    func testDailyRowWithoutSessionStillShowsDuration() {
        let s = LastNightSummary.build(day: day(sleepMin: 420), sessions: [], dayStart: dayStart, restScore: nil)
        XCTAssertEqual(s, LastNightSummary(asleepMin: 420, bedTs: nil, wakeTs: nil, restPct: nil,
                                           deepMin: nil, remMin: nil, lightMin: nil))
    }

    // MARK: Today's activities

    func testListsEveryActivityInTheWindowOldestFirst() {
        let rows = [
            workout(dayStart + 17 * 3600, "Running"),
            workout(dayStart - 600, "Cycling"),              // before the window
            workout(dayStart + 8 * 3600, "Walking"),
            workout(dayStart + 86_400, "Rowing"),            // at the exclusive end
            workout(dayStart + 12 * 3600, "Strength Trainer"),
        ]
        let out = TodayActivities.forDay(rows, from: dayStart, toExclusive: dayStart + 86_400)
        XCTAssertEqual(out.map(\.sport), ["Walking", "Strength Trainer", "Running"])
    }

    func testNoActivitiesYieldsEmpty() {
        XCTAssertTrue(TodayActivities.forDay([], from: dayStart, toExclusive: dayStart + 86_400).isEmpty)
    }
}
