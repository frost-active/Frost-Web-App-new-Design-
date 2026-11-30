package com.frostactive.aura.ui.theme

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector
import com.frostactive.aura.domain.habit.HabitKind

fun HabitKind.icon(): ImageVector = when (this) {
    HabitKind.WATER -> Icons.Filled.WaterDrop
    HabitKind.MEDS -> Icons.Filled.Medication
    HabitKind.EYE -> Icons.Filled.Visibility
    HabitKind.STRETCH -> Icons.Filled.SelfImprovement
    HabitKind.WALK -> Icons.Filled.DirectionsWalk
    HabitKind.MEDITATION -> Icons.Filled.Spa
    HabitKind.CUSTOM -> Icons.Filled.Star
    HabitKind.CLEAN -> Icons.Filled.CleaningServices
    HabitKind.HEALING -> Icons.Filled.GraphicEq
    HabitKind.POMODORO -> Icons.Filled.Timer
}
