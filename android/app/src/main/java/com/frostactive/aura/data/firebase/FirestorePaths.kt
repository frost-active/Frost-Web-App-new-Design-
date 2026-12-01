package com.frostactive.aura.data.firebase

import com.frostactive.aura.domain.ble.FrostProtocol
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore

/** Collection layout shared with the web app. Never rename anything here – production data depends on it. */
class FirestorePaths(private val db: FirebaseFirestore) {
    fun binding(mac: String): DocumentReference = db.collection("deviceBindings").document(FrostProtocol.sanitizeMac(mac))
    val bindings: CollectionReference get() = db.collection("deviceBindings")
    fun device(uid: String, mac: String): DocumentReference =
        db.collection("users").document(uid).collection("devices").document(FrostProtocol.sanitizeMac(mac))
    fun currentConfig(uid: String, mac: String): DocumentReference = device(uid, mac).collection("configs").document("current")
    fun configHistory(uid: String, mac: String): CollectionReference = device(uid, mac).collection("configHistory")
    fun statistics(mac: String): CollectionReference =
        db.collection("devices").document(FrostProtocol.sanitizeMac(mac)).collection("statistics")
    val challenges: CollectionReference get() = db.collection("challenges")
    fun challenge(id: String): DocumentReference = challenges.document(id)
    fun notifications(uid: String): CollectionReference = db.collection("users").document(uid).collection("notifications")
}
