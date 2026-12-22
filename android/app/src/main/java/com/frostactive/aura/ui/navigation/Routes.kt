package com.frostactive.aura.ui.navigation

import android.net.Uri

object Routes {
    const val HOME = "home"
    const val HABITS = "habits"
    const val INSIGHTS = "insights"
    const val CHALLENGES = "challenges"
    const val DEVICE = "device"

    const val HABIT_EDIT = "habit/{id}"
    fun habitEdit(id: String) = "habit/${Uri.encode(id)}"
    const val HYDRATION = "hydration"
    const val WELLNESS = "wellness/{kind}"
    fun wellness(kind: String) = "wellness/$kind"
    const val REPORTS = "reports"
    const val ACHIEVEMENTS = "achievements"
    const val CHALLENGE_NEW = "challenge/new"
    const val CHALLENGE_DETAIL = "challenge/{id}"
    fun challenge(id: String) = "challenge/${Uri.encode(id)}"
    const val PROFILE = "profile"

    const val SETUP = "setup"
    const val SCAN = "device/scan"
    const val RENAME = "device/rename"
    const val AUDIO = "device/audio"
    const val SOUNDS = "device/sounds"
    const val BOTTLE = "device/bottle"
    const val WIFI = "device/wifi"
    const val OTA = "device/ota"
    const val ADVANCED = "device/advanced"

    val TABS = listOf(HOME, HABITS, INSIGHTS, CHALLENGES, DEVICE)
}
