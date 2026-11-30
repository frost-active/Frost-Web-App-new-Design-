package com.frostactive.aura.feature.common

import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.model.Weekday

fun TimeOfDay.label(): String = format()

fun Set<Weekday>.summary(): String = when {
    isEmpty() || size == 7 -> "Every day"
    this == setOf(Weekday.MON, Weekday.TUE, Weekday.WED, Weekday.THU, Weekday.FRI) -> "Weekdays"
    this == setOf(Weekday.SAT, Weekday.SUN) -> "Weekends"
    else -> Weekday.entries.filter { it in this }.joinToString(" · ") { it.key.replaceFirstChar(Char::uppercase) }
}

fun minutesLabel(minutes: Int): String = when {
    minutes <= 0 -> "now"
    minutes < 60 -> "in $minutes min"
    minutes % 60 == 0 -> "in ${minutes / 60} h"
    else -> "in ${minutes / 60} h ${minutes % 60} min"
}

fun greeting(hour: Int): String = when (hour) { in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; in 17..21 -> "Good evening"; else -> "Good night" }
