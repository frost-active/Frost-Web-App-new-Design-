package com.frostactive.aura.data.repo

import com.frostactive.aura.data.firebase.FirestorePaths
import com.frostactive.aura.data.model.*
import com.google.firebase.firestore.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/** Device ownership (`deviceBindings`) and per-device settings (`users/{uid}/devices/{mac}`). */
@Singleton
class DeviceRepository @Inject constructor(private val paths: FirestorePaths) {

    // ---- binding ------------------------------------------------------------------------------------------

    private fun DocumentSnapshot.toBinding(): DeviceBinding? {
        if (!exists()) return null
        val mac = getString("macAddress") ?: return null
        return DeviceBinding(mac, getString("boundEmail").orEmpty(), getString("boundUid").orEmpty(), getTimestamp("boundAt")?.toDate()?.time)
    }

    fun observeBinding(mac: String): Flow<DeviceBinding?> = callbackFlow {
        val reg = paths.binding(mac).addSnapshotListener { snap, err ->
            if (err != null) { close(err); return@addSnapshotListener }
            trySend(snap?.toBinding())
        }
        awaitClose { reg.remove() }
    }

    /** Latest binding owned by [uid] (accounts normally have one). */
    suspend fun latestBindingFor(uid: String): DeviceBinding? =
        paths.bindings.whereEqualTo("boundUid", uid).get().await().documents
            .mapNotNull { it.toBinding() }.maxByOrNull { it.boundAtMillis ?: 0L }

    suspend fun bindingState(mac: String, uid: String): BindingState {
        val b = paths.binding(mac).get().await().toBinding() ?: return BindingState.Unbound
        return if (b.boundUid == uid) BindingState.Owned(b) else BindingState.OtherAccount(b)
    }

    /**
     * Binds the device to the signed-in account. Mirrors the web transaction, with one deliberate difference: when the
     * device is already bound to this account nothing is written (the production rules forbid updating a binding).
     */
    suspend fun bind(mac: String, uid: String, email: String): Result<Unit> = try {
        val ref = paths.binding(mac)
        ref.firestore.runTransaction { tx ->
            val existing = tx.get(ref)
            if (existing.exists()) {
                val owner = existing.getString("boundUid")
                if (owner == uid) return@runTransaction
                throw FirebaseFirestoreException(OTHER_ACCOUNT, FirebaseFirestoreException.Code.PERMISSION_DENIED)
            }
            tx.set(ref, mapOf("macAddress" to mac, "boundEmail" to email, "boundUid" to uid, "boundAt" to FieldValue.serverTimestamp()))
        }.await()
        Result.success(Unit)
    } catch (e: Exception) {
        Result.failure(Exception(if (e.message == OTHER_ACCOUNT || (e as? FirebaseFirestoreException)?.message == OTHER_ACCOUNT) OTHER_ACCOUNT else e.message ?: "Unable to bind this device.", e))
    }

    suspend fun ensureOwnership(mac: String?, uid: String): OwnershipCheck {
        val m = mac?.trim().orEmpty()
        if (m.isEmpty()) return OwnershipCheck(false, "Connect your Frost device before syncing.")
        val snap = paths.binding(m).get().await()
        if (!snap.exists()) return OwnershipCheck(false, "This Frost device is not bound to your account yet. Bind the device before syncing.")
        val owner = snap.getString("boundUid")
        if (!owner.isNullOrEmpty() && owner != uid) return OwnershipCheck(false, OTHER_ACCOUNT)
        return OwnershipCheck(true)
    }

    // ---- device document ---------------------------------------------------------------------------------

    fun observeDevice(uid: String, mac: String): Flow<DeviceDoc> = callbackFlow {
        val reg = paths.device(uid, mac).addSnapshotListener { snap, err ->
            if (err != null) { close(err); return@addSnapshotListener }
            trySend(snap?.toDeviceDoc() ?: DeviceDoc())
        }
        awaitClose { reg.remove() }
    }

    suspend fun getDevice(uid: String, mac: String): DeviceDoc = paths.device(uid, mac).get().await().toDeviceDoc()

    suspend fun saveDailyGoal(uid: String, mac: String, goalMl: Int) {
        paths.device(uid, mac).set(mapOf("dailyGoalMl" to maxOf(0, goalMl)), SetOptions.merge()).await()
    }

    suspend fun saveDeviceName(uid: String, mac: String, name: String): Result<Unit> {
        val n = name.trim()
        if (n.isEmpty() || n.length > 32) return Result.failure(Exception("Enter a device name between 1 and 32 characters."))
        return try {
            val own = ensureOwnership(mac, uid)
            if (!own.allowed) return Result.failure(Exception(own.message))
            paths.device(uid, mac).set(mapOf("deviceName" to n, "deviceNameUpdatedAt" to FieldValue.serverTimestamp()), SetOptions.merge()).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(Exception("The device was renamed, but its name could not be saved to your account.", e))
        }
    }

    suspend fun saveDnd(uid: String, mac: String, enabled: Boolean) {
        paths.device(uid, mac).set(mapOf("dndEnabled" to enabled), SetOptions.merge()).await()
    }

    suspend fun saveFirmware(uid: String, mac: String, fields: Map<String, Any?>) {
        paths.device(uid, mac).set(fields + ("updatedAt" to FieldValue.serverTimestamp()), SetOptions.merge()).await()
    }

    /** Bottle calibration flags (`DeviceBottleSync.ts`). */
    suspend fun saveBottle(uid: String, mac: String, calibrated: Boolean?, learning: Boolean?) {
        val data = HashMap<String, Any?>()
        if (calibrated == true) {
            data["bottleCalibrationStatus"] = "calibrated"; data["bottleName"] = "IN USE"; data["bottleCalibratedAt"] = FieldValue.serverTimestamp()
        }
        if (learning != null) data["bottleLearningEnabled"] = learning
        data["bottleUpdatedAt"] = FieldValue.serverTimestamp()
        paths.device(uid, mac).set(data, SetOptions.merge()).await()
    }

    private fun DocumentSnapshot.toDeviceDoc() = DeviceDoc(
        dailyGoalMl = getLong("dailyGoalMl")?.toInt()?.takeIf { it > 0 },
        dndEnabled = getBoolean("dndEnabled") == true,
        deviceName = getString("deviceName"),
        firmwareVersion = getString("firmware_version"),
        latestFirmwareVersion = getString("latest_firmware_version"),
        firmwareUpdateAvailable = getBoolean("firmware_update_available") == true,
        firmwareOtaBusy = getBoolean("firmware_ota_busy") == true,
        firmwareLastCheckedAt = getLong("firmware_last_checked_at"),
        bottleCalibrated = getString("bottleCalibrationStatus") == "calibrated",
        bottleLearningEnabled = getBoolean("bottleLearningEnabled") == true,
    )

    companion object {
        const val OTHER_ACCOUNT = "This Frost device is linked to another account. Sign in with the registered account to sync."
    }
}
