package com.noop.ui

import com.noop.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.noop.analytics.AutoWorkoutDetector
import com.noop.analytics.AutoWorkoutDetectorTrace
import com.noop.data.DailyMetric
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * AutoWorkoutNudge — the NON-DESTRUCTIVE "looks like a workout" Today card (MVP auto-detect, opt-in).
 *
 * Android twin of iOS `AutoWorkoutCard` (Strand/Screens/AutoWorkoutCard.swift), wired to the byte-parity
 * [AutoWorkoutDetector]. Gated on [NoopPrefs.autoDetectWorkouts] (default OFF) — when off, NOTHING runs
 * and nothing renders. When on, after Today appears (and whenever the data refreshes) it scans the last
 * couple of days of strap HR through the pure detector, excludes any window that OVERLAPS a saved workout
 * (any source) or was previously dismissed, and surfaces ONE card — the most recent candidate:
 *
 *   "Looks like a workout around <start>–<end> (avg HR <avg>, <dur> min). Save it?"
 *
 * SAVE → builds a manual-style "Workout" row over the window (avg HR filled) via
 * [WorkoutEditing.editSeed] + [com.noop.data.WhoopRepository.saveManualWorkout], saved AT ONCE. EDIT →
 * opens the same [ManualWorkoutDialog] the Workouts screen uses, PRE-FILLED with that same seed but NOT
 * yet saved — Cancel leaves the card untouched; Save persists the (possibly retimed/relabelled) result
 * through the identical manual-save path and ALSO records the original detected span as dismissed, so
 * the suggestion never returns even if the saved times no longer overlap it. DISMISS (× or
 * "Delete") → records the window in the durable, SEPARATE [AutoWorkoutPrefs] dismissed set so it
 * never re-prompts. It NEVER creates a workout without the user tapping Save (in either flow).
 *
 * Design-Reset compliant: a flat accent-tinted [NoopCard], NoopMetrics tokens, no gold — matching the
 * other Today cards (matches the iOS source exactly).
 */

/** The strap source the scan + saves use, matching the rest of Today ("my-whoop"). */
private const val AUTO_DETECT_DEVICE = "my-whoop"

// The generic sport label for a saved auto-detected bout ("Workout", the user can re-label via
// Workouts → Edit) is now owned by WorkoutEditing.editSeed — both the plain Save button and the Edit
// dialog's pre-fill go through it, so the label can't drift between the two paths.

/** Days of HR history the scan covers — matches the iOS `autoDetectCandidate(daysBack: 2)`. */
private const val AUTO_DETECT_DAYS_BACK = 2L

private sealed interface AutoWorkoutDay {
    data object Today : AutoWorkoutDay
    data object Yesterday : AutoWorkoutDay
    data class OnDate(val epochSec: Long) : AutoWorkoutDay
}

private fun autoWorkoutDay(epochSec: Long): AutoWorkoutDay {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochSecond(epochSec).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    return when (day) {
        today -> AutoWorkoutDay.Today
        today.minusDays(1) -> AutoWorkoutDay.Yesterday
        else -> AutoWorkoutDay.OnDate(epochSec)
    }
}

@Composable
fun AutoWorkoutNudgeCard(
    viewModel: AppViewModel,
    days: List<DailyMetric>,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    // Read once — SharedPreferences isn't reactive; when off, the whole feature is invisible + inert.
    val enabled = remember { NoopPrefs.autoDetectWorkouts(context) }
    if (!enabled) return

    // The single surfaced candidate (null = nothing to suggest). Re-scanned whenever the day data grows.
    var candidate by remember { mutableStateOf<AutoWorkoutDetector.DetectedWorkout?>(null) }
    // Hide immediately on Save/X without waiting for the next reload (mirrors iOS `handledThisSession`).
    var handledThisSession by remember { mutableStateOf(false) }
    // #workout-edit-auto-detect: the candidate whose Edit button was tapped — drives ManualWorkoutDialog,
    // pre-filled via WorkoutEditing.editSeed. null = no dialog. Cancelling it leaves the card untouched
    // (mirrors iOS AutoWorkoutCard's editTarget).
    var editTarget by remember { mutableStateOf<AutoWorkoutDetector.DetectedWorkout?>(null) }

    // Re-scan after Today appears / when the data refreshes (days = the recompute trigger; the Android
    // analog of the iOS refreshSeq). All reads + detection run off the main thread. Mirrors `reload()`.
    LaunchedEffect(days, enabled) {
        val next = runCatching { autoDetectCandidate(viewModel, context, days) }.getOrNull()
        // A fresh scan that surfaces a DIFFERENT window resets the session guard so a new bout can show.
        if (next != candidate) handledThisSession = false
        candidate = next
    }

    // #workout-edit-auto-detect: the Edit dialog, pre-filled via WorkoutEditing.editSeed. Rendered
    // UNCONDITIONALLY (ahead of the early-return below) so it survives `handledThisSession`/`candidate`
    // changing underneath it — mirrors iOS `AutoWorkoutCard` attaching `.sheet(item: $editTarget)` on the
    // outer Group rather than inside the card's own conditional body. Cancel leaves the card exactly as
    // it was (no state changes below `onDismiss`). Save always persists a fresh ADD (replacing = null —
    // this seed was never itself stored, so there is nothing to replace, mirroring iOS's AutoWorkoutCard
    // ignoring the dialog's echoed `replacing`), then records the ORIGINAL detected span as dismissed so
    // the suggestion never returns — including when the user moved the saved row's start/stop away from
    // the window that triggered it.
    editTarget?.let { target ->
        val seed = WorkoutEditing.editSeed(target, deviceId = viewModel.deviceId)
        if (seed != null) {
            ManualWorkoutDialog(
                editing = seed,
                onDismiss = { editTarget = null },
                onSave = { saved, _ ->
                    // #214: save on the ViewModel's scope (survives this composable being torn down the
                    // instant handledThisSession flips), same reasoning as the plain Save button below.
                    viewModel.saveManualWorkout(saved, replacing = null)
                    AutoWorkoutPrefs.dismiss(context, target)
                    editTarget = null
                    handledThisSession = true
                    candidate = null
                },
            )
        }
    }

    val w = candidate
    if (handledThisSession || w == null) return
    val timeFormatter = remember(locale) {
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).withZone(ZoneId.systemDefault())
    }
    val startTime = timeFormatter.format(Instant.ofEpochSecond(w.startSec))
    val endTime = timeFormatter.format(Instant.ofEpochSecond(w.endSec))
    val prompt = when (val day = autoWorkoutDay(w.startSec)) {
        AutoWorkoutDay.Today -> uiString(R.string.today_auto_workout_prompt_today, startTime, endTime, w.avgBpm, w.durationMin)
        AutoWorkoutDay.Yesterday -> uiString(R.string.today_auto_workout_prompt_yesterday, startTime, endTime, w.avgBpm, w.durationMin)
        is AutoWorkoutDay.OnDate -> {
            val dateFormatter = remember(locale) {
                DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).withZone(ZoneId.systemDefault())
            }
            uiString(
                R.string.today_auto_workout_prompt_date,
                dateFormatter.format(Instant.ofEpochSecond(day.epochSec)), startTime, endTime, w.avgBpm, w.durationMin,
            )
        }
    }

    NoopCard(tint = Palette.accent) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.AutoMirrored.Filled.DirectionsRun,
                        contentDescription = null,
                        tint = Palette.accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(uiString(R.string.l10n_auto_workout_nudge_looks_like_a_workout_e745e403), style = NoopType.headline, color = Palette.textPrimary)
                }
                // Standard × dismiss → record the window durably so it never re-prompts.
                IconButton(
                    onClick = {
                        AutoWorkoutPrefs.dismiss(context, w)
                        handledThisSession = true
                        candidate = null
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(Metrics.iconButton)
                        .semantics { contentDescription = uiString(R.string.l10n_auto_workout_nudge_dismiss_this_workout_suggestion_52ace8f3) },
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = null,
                        tint = Palette.textTertiary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            Text(
                prompt,
                style = NoopType.footnote,
                color = Palette.textSecondary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = {
                        // Build the manual-style "Workout" row over the detected window (avg HR filled),
                        // saved via the SAME manual path the Workouts screen uses. editSeed is pure.
                        // Save under the ACTIVE strap id (what the Workouts union reads, #200/#814),
                        // mirroring iOS `saveDetectedWorkout`. Not the visibility fix (workoutsUnion
                        // reads "my-whoop" too) but keeps the id consistent with the list + exclusion.
                        val row = WorkoutEditing.editSeed(w, deviceId = viewModel.deviceId)
                        // #214 ROOT CAUSE: save on the ViewModel's scope, NOT the card's. Setting
                        // handledThisSession=true removes this card from composition immediately (see the
                        // `return` gate above), which CANCELS its rememberCoroutineScope — so the old
                        // `scope.launch { saveManualWorkout }` was killed before the suspend DB write
                        // committed. The workout never saved and the card kept re-prompting. viewModel
                        // .saveManualWorkout runs on viewModelScope (survives) + reloads the list itself.
                        if (row != null) viewModel.saveManualWorkout(row)
                        handledThisSession = true
                        candidate = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Palette.accent, contentColor = Palette.surfaceBase,
                    ),
                ) { Text(uiString(R.string.l10n_auto_workout_nudge_save_it_01d23661)) }

                // #workout-edit-auto-detect: open the same manual-add dialog the Workouts screen uses,
                // pre-filled with the detected window, so the user can correct the times/sport BEFORE it
                // saves rather than after.
                OutlinedButton(onClick = { editTarget = w }) {
                    Text(uiString(R.string.l10n_today_screen_edit_5301648d), color = Palette.textSecondary)
                }

                OutlinedButton(
                    onClick = {
                        AutoWorkoutPrefs.dismiss(context, w)
                        handledThisSession = true
                        candidate = null
                    },
                ) { Text(uiString(R.string.workout_action_delete), color = Palette.textSecondary, maxLines = 1) }
            }
        }
    }
}

/**
 * Pure read + suggestion path mirroring iOS `Repository.autoDetectCandidate(daysBack:)`. Scans the last
 * [AUTO_DETECT_DAYS_BACK] days of HR, runs the byte-parity detector, excludes saved + dismissed windows,
 * and returns the MOST RECENT surviving candidate (newest first), or null. Never writes anything.
 */
private suspend fun autoDetectCandidate(
    viewModel: AppViewModel,
    context: android.content.Context,
    days: List<DailyMetric>,
): AutoWorkoutDetector.DetectedWorkout? {
    val nowSec = System.currentTimeMillis() / 1000
    val fromSec = nowSec - AUTO_DETECT_DAYS_BACK * 86_400L
    val repo = viewModel.repo

    // #767/#717: read HR over the ACTIVE-strap UNION, not the hardcoded "my-whoop" id. A live-BLE strap
    // banks its raw under its OWN fresh id ("whoop-<uuid>", #908), so a read pinned to "my-whoop" finds
    // NOTHING and auto-detect goes silent — even though sleep/charge (which read the union) keep working.
    // Mirrors iOS Repository.autoDetectCandidate(), which reads the hrSamples(from:to:) union.
    val hr = repo.hrSamplesUnion(viewModel.deviceId, fromSec, nowSec, limit = 200_000)
    if (hr.size < 2) return null

    // Resting HR: most recent nightly RHR in history, else the detector's own default (60). Byte-faithful
    // to iOS `days.last(where: { restingHr != nil })?.restingHr`.
    val restingHr = days.lastOrNull { it.restingHr != null }?.restingHr

    // Exclude EVERY already-saved workout window (any source — strap/manual, Apple Health, Health Connect,
    // computed "detected" bouts, imported lifting). Matches the iOS `workoutRows()` source union.
    val computed = repo.computedDeviceId(AUTO_DETECT_DEVICE)
    val saved = (
        repo.workouts(AUTO_DETECT_DEVICE, fromSec, nowSec) +
            // #214: also exclude workouts under the ACTIVE strap id — the id we now SAVE under. Without
            // this the just-saved workout wouldn't be seen by the overlap exclusion and the card would
            // re-prompt for the same window. (Equals "my-whoop" for a legacy install, a harmless dup.)
            repo.workouts(viewModel.deviceId, fromSec, nowSec) +
            repo.workouts("apple-health", fromSec, nowSec) +
            repo.workouts("health-connect", fromSec, nowSec) +
            repo.workouts(computed, fromSec, nowSec) +
            repo.workouts("lifting", fromSec, nowSec)
        ).map { it.startTs to it.endTs }

    // Workouts & GPS test mode (Test Centre): when on, run the diagnostic twin which returns the SAME
    // candidates detect(...) does (it reuses detect verbatim) plus the inputs / thresholds / per-window why
    // trace, routed to the .workouts-tagged strap log. Zero-cost when off: one SharedPreferences bool read,
    // and detectTrace is only called on that branch, so the default path runs the untraced detect.
    val candidates = if (com.noop.testcentre.TestCentre.from(context)
            .active(com.noop.testcentre.TestDomain.WORKOUTS)
    ) {
        val (results, trace) = AutoWorkoutDetectorTrace.detectTrace(
            hr = hr,
            restingHR = restingHr,
            gravity = emptyList(),
            savedWorkouts = saved,
            path = "autoDetect",
        )
        for (line in trace) viewModel.ble.externalLog(line, com.noop.testcentre.TestDomain.WORKOUTS)
        results
    } else {
        AutoWorkoutDetector.detect(
            hr = hr,
            restingHR = restingHr,
            gravity = emptyList(), // HR-only MVP (matches iOS passing motion: nil)
            savedWorkouts = saved,
        )
    }
    // Drop anything the user already dismissed, then take the most recent. Mirrors iOS exactly.
    val dismissed = AutoWorkoutPrefs.dismissed(context)
    return candidates
        .filter { AutoWorkoutPrefs.token(it) !in dismissed }
        .maxByOrNull { it.startSec }
}
