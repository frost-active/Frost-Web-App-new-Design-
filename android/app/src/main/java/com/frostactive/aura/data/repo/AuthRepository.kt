package com.frostactive.aura.data.repo

import com.frostactive.aura.data.model.AuthUser
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/** Firebase Authentication – same user pool as the web app (email/password + Google). */
@Singleton
class AuthRepository @Inject constructor(private val auth: FirebaseAuth) {

    val user: Flow<AuthUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser?.toAuthUser()) }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    val current: AuthUser? get() = auth.currentUser?.toAuthUser()

    suspend fun signIn(email: String, password: String): Result<Unit> = runAuth { auth.signInWithEmailAndPassword(email.trim(), password).await() }

    suspend fun register(name: String, email: String, password: String): Result<Unit> = runAuth {
        val result = auth.createUserWithEmailAndPassword(email.trim(), password).await()
        if (name.isNotBlank()) result.user?.updateProfile(userProfileChangeRequest { displayName = name.trim() })?.await()
        result.user?.reload()?.await()
    }

    suspend fun signInWithGoogleIdToken(idToken: String): Result<Unit> = runAuth {
        auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
    }

    suspend fun sendPasswordReset(email: String): Result<Unit> = runAuth { auth.sendPasswordResetEmail(email.trim()).await() }

    fun signOut() = auth.signOut()

    private suspend fun runAuth(block: suspend () -> Unit): Result<Unit> = try {
        block(); Result.success(Unit)
    } catch (e: Exception) {
        Result.failure(AuthException(messageFor(e), e))
    }

    class AuthException(message: String, cause: Throwable?) : Exception(message, cause)

    companion object {
        /** Same wording as `authMessage()` in AuthScreen.tsx. */
        fun messageFor(e: Throwable): String {
            if (e is FirebaseNetworkException) return "Network error. Check your connection and try again."
            val code = (e as? FirebaseAuthException)?.errorCode.orEmpty()
            return when (code) {
                "ERROR_INVALID_CREDENTIAL", "ERROR_WRONG_PASSWORD", "ERROR_INVALID_LOGIN_CREDENTIALS" -> "That email or password is not correct."
                "ERROR_EMAIL_ALREADY_IN_USE" -> "An account already exists for this email."
                "ERROR_WEAK_PASSWORD" -> "Use a password with at least 6 characters."
                "ERROR_INVALID_EMAIL" -> "Enter a valid email address."
                "ERROR_USER_NOT_FOUND" -> "No account was found for this email."
                "ERROR_TOO_MANY_REQUESTS" -> "Too many attempts. Wait a moment and try again."
                else -> when {
                    e is FirebaseAuthInvalidCredentialsException -> "That email or password is not correct."
                    e is FirebaseAuthInvalidUserException -> "No account was found for this email."
                    e is FirebaseAuthUserCollisionException -> "An account already exists for this email."
                    else -> "Authentication failed. Please try again."
                }
            }
        }
    }
}

private fun FirebaseUser.toAuthUser() = AuthUser(uid, displayName, email, photoUrl?.toString())
