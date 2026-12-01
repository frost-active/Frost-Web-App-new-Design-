package com.frostactive.aura.data.model

import kotlinx.serialization.json.JsonObject

data class AuthUser(val uid: String, val displayName: String?, val email: String?, val photoUrl: String?) {
    val shownName: String get() = displayName?.takeIf { it.isNotBlank() } ?: email?.substringBefore('@') ?: "Friend"
}

/** `deviceBindings/{mac-with-dashes}` */
data class DeviceBinding(val macAddress: String, val boundEmail: String, val boundUid: String, val boundAtMillis: Long?)

sealed interface BindingState {
    data object Unknown : BindingState
    data object Unbound : BindingState
    data class Owned(val binding: DeviceBinding) : BindingState
    data class OtherAccount(val binding: DeviceBinding) : BindingState
}

data class OwnershipCheck(val allowed: Boolean, val message: String = "")

/** `users/{uid}/devices/{mac}` – the fields the web app writes. */
data class DeviceDoc(
    val dailyGoalMl: Int? = null,
    val dndEnabled: Boolean = false,
    val deviceName: String? = null,
    val firmwareVersion: String? = null,
    val latestFirmwareVersion: String? = null,
    val firmwareUpdateAvailable: Boolean = false,
    val firmwareOtaBusy: Boolean = false,
    val firmwareLastCheckedAt: Long? = null,
    val bottleCalibrated: Boolean = false,
    val bottleLearningEnabled: Boolean = false,
)

/** `users/{uid}/devices/{mac}/configs/current` */
data class SavedConfig(val config: JsonObject, val lastSyncedAtMillis: Long?)

sealed interface SyncResult {
    data object UpToDate : SyncResult
    data object Synced : SyncResult
    /** Written to the device but could not be saved to the account – the previous cloud copy is unchanged. */
    data class NotSaved(val message: String) : SyncResult
}
