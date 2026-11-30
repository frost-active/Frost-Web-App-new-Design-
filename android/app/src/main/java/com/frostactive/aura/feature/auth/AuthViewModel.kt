package com.frostactive.aura.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.frostactive.aura.data.repo.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class AuthMode { LOGIN, REGISTER, RESET }

data class AuthUiState(
    val mode: AuthMode = AuthMode.LOGIN,
    val name: String = "",
    val email: String = "",
    val password: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val info: String? = null,
) {
    val canSubmit: Boolean get() = !busy && email.isNotBlank() && when (mode) {
        AuthMode.LOGIN -> password.isNotEmpty()
        AuthMode.REGISTER -> password.length >= 6
        AuthMode.RESET -> true
    }
}

@HiltViewModel
class AuthViewModel @Inject constructor(private val auth: AuthRepository) : ViewModel() {
    private val _state = MutableStateFlow(AuthUiState())
    val state: StateFlow<AuthUiState> = _state.asStateFlow()

    fun setMode(mode: AuthMode) = _state.update { it.copy(mode = mode, error = null, info = null, password = "") }
    fun onName(v: String) = _state.update { it.copy(name = v, error = null) }
    fun onEmail(v: String) = _state.update { it.copy(email = v, error = null) }
    fun onPassword(v: String) = _state.update { it.copy(password = v, error = null) }
    fun dismissError() = _state.update { it.copy(error = null) }

    fun submit() {
        val s = _state.value
        if (!s.canSubmit) return
        _state.update { it.copy(busy = true, error = null, info = null) }
        viewModelScope.launch {
            val result = when (s.mode) {
                AuthMode.LOGIN -> auth.signIn(s.email, s.password)
                AuthMode.REGISTER -> auth.register(s.name, s.email, s.password)
                AuthMode.RESET -> auth.sendPasswordReset(s.email)
            }
            result.onSuccess {
                _state.update { st ->
                    if (st.mode == AuthMode.RESET) st.copy(busy = false, info = "If an account exists for ${st.email.trim()}, a reset link is on its way.", mode = AuthMode.LOGIN)
                    else st.copy(busy = false)
                }
            }.onFailure { e -> _state.update { it.copy(busy = false, error = e.message) } }
        }
    }

    fun googleToken(result: Result<String>) {
        result.onFailure { e -> _state.update { it.copy(error = e.message, busy = false) }; return }
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            auth.signInWithGoogleIdToken(result.getOrThrow())
                .onSuccess { _state.update { it.copy(busy = false) } }
                .onFailure { e -> _state.update { it.copy(busy = false, error = e.message) } }
        }
    }

    fun googleFailed(message: String) = _state.update { it.copy(error = message) }
}
