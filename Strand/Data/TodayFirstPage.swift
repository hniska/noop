import Foundation
import WhoopStore

// MARK: - Today first page (own build)
//
// Pure, display-only helpers behind the Today "Last night" card and the "Today's activities" list. Nothing
// is computed or stored differently; these only pick and shape rows Today already loads. The Android twin
// lives in `TodayMetricsLogic.kt` (`lastNightSummary` / `todayActivities`) and is pinned by the same cases.

/// The compact sleep read-out for the night that ended on the selected day.
struct LastNightSummary: Equatable {
    let asleepMin: Double?
    let bedTs: Int?
    let wakeTs: Int?
    let restPct: Double?
    let deepMin: Double?
    let remMin: Double?
    let lightMin: Double?

    /// Pick the longest session that ENDS inside `[dayStart, dayStart + 24 h)` (the main night, not a nap)
    /// and combine it with the day's stored sleep figures. Asleep time prefers the daily row and falls back
    /// to the session span. Returns nil when there is neither a daily sleep total nor a session.
    static func build(day: DailyMetric?, sessions: [CachedSleepSession], dayStart: Int,
                      restScore: Double?) -> LastNightSummary? {
        let dayEnd = dayStart + 86_400
        let night = sessions
            .filter { $0.endTs >= dayStart && $0.endTs < dayEnd }
            .max { ($0.endTs - $0.effectiveStartTs) < ($1.endTs - $1.effectiveStartTs) }
        let asleep = day?.totalSleepMin ?? night.map { Double($0.endTs - $0.effectiveStartTs) / 60 }
        guard let asleep else { return nil }
        return LastNightSummary(asleepMin: asleep, bedTs: night?.effectiveStartTs, wakeTs: night?.endTs,
                                restPct: restScore, deepMin: day?.deepMin, remMin: day?.remMin,
                                lightMin: day?.lightMin)
    }
}

enum TodayActivities {
    /// Every activity that STARTS inside `[from, toExclusive)`, cross-source duplicates collapsed, oldest
    /// first so the list reads as the day's timeline.
    static func forDay(_ rows: [WorkoutRow], from: Int, toExclusive: Int) -> [WorkoutRow] {
        WorkoutSource.dedupCrossSource(rows)
            .filter { $0.startTs >= from && $0.startTs < toExclusive }
            .sorted { $0.startTs < $1.startTs }
    }
}
