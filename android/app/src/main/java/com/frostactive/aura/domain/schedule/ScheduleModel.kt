package com.frostactive.aura.domain.schedule

import com.frostactive.aura.domain.model.DateWindow
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.model.Weekday
import java.time.LocalDate

/** Typed equivalent of the web app's schedule model (`defaultConfig` + the My-day habit list). */

enum class WindowKind(val jsonKey: String, val habitId: String, val label: String) {
    HYDRATION("hydration", "water", "Hydration"),
    STRETCH("stretch", "stretch", "Stretch"),
    EYE("eye", "eye", "Eye break"),
    WALK("walk", "walk", "Walk"),
}

/** Display coordinates the device uses for free text (medication / custom). */
data class TextStyle(
    val x: Int = 120, val y: Int = 100, val size: Int = 1,
    val color: Int = 65535, val align: Int = 1, val width: Int = 180,
)

data class WindowHabit(
    val kind: WindowKind,
    val enabled: Boolean,
    val times: List<TimeOfDay>,
    val days: Set<Weekday> = Weekday.ALL,
    val displayMs: Long = 60_000,
    val window: DateWindow? = null,
)

data class MeditationHabit(
    val enabled: Boolean = true,
    val days: Set<Weekday> = Weekday.ALL,
    val start: TimeOfDay = TimeOfDay(7, 0),
    val durationSec: Int = 1800,
    val window: DateWindow? = null,
) {
    val durationMin: Double get() = durationSec / 60.0
}

data class Medicine(
    val id: String,
    val label: String,
    val enabled: Boolean = true,
    val start: LocalDate? = null,
    val days: Set<Weekday> = Weekday.ALL,
    val doses: List<TimeOfDay>,
    val window: DateWindow? = null,
    val style: TextStyle = TextStyle(y = 135),
)

data class MedicationSettings(
    val enabled: Boolean = false,
    val snoozeMin: Int = 15,
    val displayMs: Long = 60_000,
    val medicines: List<Medicine> = emptyList(),
)

enum class CustomType { RECURRING, ABSOLUTE }

/** Metadata the web app keeps in `ui_meta.custom` for challenge-managed habits. */
data class ChallengeLink(
    val challengeId: String,
    val role: String?,          // "source" | "device"
    val status: String?,        // pending | active | completed | cancelled
    val startDate: LocalDate?,
    val endDate: LocalDate?,
) {
    val isDeviceEvent: Boolean get() = role == "device"
    val isExpired: Boolean get() = status == "completed" || status == "cancelled"
}

data class CustomHabit(
    val id: String,
    val label: String,
    val enabled: Boolean = true,
    val times: List<TimeOfDay>,
    val displayMs: Long = 60_000,
    val type: CustomType = CustomType.RECURRING,
    val date: LocalDate? = null,
    val days: Set<Weekday> = Weekday.ALL,
    val window: DateWindow? = null,
    val style: TextStyle = TextStyle(),
    val challenge: ChallengeLink? = null,
    val modePairId: String? = null,
)

data class CustomSettings(
    val enabled: Boolean = false,
    val events: List<CustomHabit> = emptyList(),
)

data class BottleClean(
    val enabled: Boolean = true,
    val intervalDays: Int = 1,
    val time: TimeOfDay = TimeOfDay(18, 0),
    val displayMs: Long = 60_000,
    val window: DateWindow? = null,
)

data class Healing(
    val enabled: Boolean = true,
    val requireDock: Boolean = true,
    val starts: List<TimeOfDay> = listOf(TimeOfDay(11, 0), TimeOfDay(16, 0)),
    val durationMin: Int = 60,
    val days: Set<Weekday> = Weekday.ALL,
    val tracks: List<Int> = emptyList(),
)

data class CounterStyle(
    val x: Int = 118, val y: Int = 105, val textSize: Int = 1, val textColor: Int = 65535, val textAlign: Int = 1,
)

data class Pomodoro(
    val enabled: Boolean = true,
    val focusMin: Int = 25,
    val breakMin: Int = 5,
    val cycles: Int = 4,
    val starts: List<TimeOfDay> = listOf(TimeOfDay(10, 30), TimeOfDay(14, 30)),
    val days: Set<Weekday> = Weekday.ALL,
    val window: DateWindow? = null,
    val focusCounter: CounterStyle = CounterStyle(),
    val breakCounter: CounterStyle = CounterStyle(),
    val tracks: List<Int> = emptyList(),
) {
    /** One lap spans the whole session: (Focus + Break) x Cycles. */
    val sessionMinutes: Int get() = (focusMin + breakMin) * cycles
}

data class AudioSettings(
    val volume: Int = 15,
    val pomodoroEnabled: Boolean = true,
    val meditationEnabled: Boolean = true,
    val meditationTracks: List<Int> = emptyList(),
)

/**
 * Everything the Configure tab edits. [habitIds] is the "Your habits" list: only listed habits are emitted
 * as enabled (the web's `cfgVisible`). Ids are `water|stretch|eye|walk|meditation|clean|healing|pomodoro|meds:<id>|custom:<id>`.
 */
data class DeviceSchedule(
    val hydration: WindowHabit,
    val stretch: WindowHabit,
    val eye: WindowHabit,
    val walk: WindowHabit,
    val meditation: MeditationHabit = MeditationHabit(),
    val medication: MedicationSettings = MedicationSettings(),
    val custom: CustomSettings = CustomSettings(),
    val bottleClean: BottleClean = BottleClean(),
    val healing: Healing = Healing(),
    val pomodoro: Pomodoro = Pomodoro(),
    val audio: AudioSettings = AudioSettings(),
    val goalMl: Int = 2000,
    val habitIds: Set<String> = emptySet(),
) {
    fun window(kind: WindowKind): WindowHabit = when (kind) {
        WindowKind.HYDRATION -> hydration; WindowKind.STRETCH -> stretch
        WindowKind.EYE -> eye; WindowKind.WALK -> walk
    }

    fun withWindow(habit: WindowHabit): DeviceSchedule = when (habit.kind) {
        WindowKind.HYDRATION -> copy(hydration = habit); WindowKind.STRETCH -> copy(stretch = habit)
        WindowKind.EYE -> copy(eye = habit); WindowKind.WALK -> copy(walk = habit)
    }

    fun isListed(id: String): Boolean = id in habitIds

    companion object {
        private fun hoursRange(fromH: Int, toH: Int, stepMinutes: Int): List<TimeOfDay> {
            val out = mutableListOf<TimeOfDay>()
            var m = fromH * 60
            while (m <= toH * 60) { out += TimeOfDay.ofMinutes(m); m += stepMinutes }
            return out
        }

        /** Mirrors `defaultConfig.ts` (interval windows materialised to cue times, as the web app does). */
        fun factoryDefault(): DeviceSchedule = DeviceSchedule(
            hydration = WindowHabit(WindowKind.HYDRATION, true, hoursRange(10, 19, 60)),
            stretch = WindowHabit(WindowKind.STRETCH, true, listOf(TimeOfDay(12, 0))),
            eye = WindowHabit(WindowKind.EYE, true, hoursRange(10, 19, 45)),
            walk = WindowHabit(WindowKind.WALK, true, listOf(TimeOfDay(15, 0))),
            meditation = MeditationHabit(),
        )
    }
}
