package com.frostactive.aura

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.frostactive.aura.data.local.AppSettings
import com.frostactive.aura.data.local.SettingsStore
import com.frostactive.aura.data.local.ThemeMode
import com.frostactive.aura.data.model.AuthUser
import com.frostactive.aura.data.repo.AuthRepository
import com.frostactive.aura.feature.auth.AuthScreen
import com.frostactive.aura.feature.onboarding.OnboardingScreen
import com.frostactive.aura.notifications.ChallengeNotifier
import com.frostactive.aura.notifications.DailySummaryWorker
import com.frostactive.aura.ui.components.EmptyState
import com.frostactive.aura.ui.components.FrostBackground
import com.frostactive.aura.ui.navigation.FrostMainScaffold
import com.frostactive.aura.ui.theme.FrostTheme
import com.google.firebase.FirebaseApp
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class RootViewModel @Inject constructor(
    auth: AuthRepository, private val settings: SettingsStore, val notifier: ChallengeNotifier,
) : ViewModel() {
    val user: StateFlow<AuthUser?> = auth.user.stateIn(viewModelScope, SharingStarted.Eagerly, auth.current)
    val prefs: StateFlow<AppSettings?> = settings.settings.map<AppSettings, AppSettings?> { it }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    fun onboardingDone() { viewModelScope.launch { settings.finishOnboarding() } }
    fun setupDone() { viewModelScope.launch { settings.finishSetup() } }
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val configured = FirebaseApp.getApps(this).isNotEmpty()
        setContent {
            if (!configured) FrostTheme { FirebaseSetupNeeded() } else FrostRoot()
        }
    }
}

@Composable
private fun FrostRoot(vm: RootViewModel = hiltViewModel()) {
    val user by vm.user.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    FrostTheme(prefs?.theme ?: ThemeMode.DARK) {
        val p = prefs
        when {
            p == null -> FrostBackground {}
            user == null -> AuthScreen()
            !p.onboardingDone -> OnboardingScreen(onFinished = vm::onboardingDone)
            else -> {
                LaunchedEffect(Unit) { vm.notifier.start() }
                LaunchedEffect(p.dailySummary, p.dailySummaryHour) { DailySummaryWorker.schedule(context, p.dailySummaryHour, p.dailySummary) }
                FrostMainScaffold(setupPending = p.setupPending, onSetupDone = vm::setupDone)
            }
        }
    }
}

@Composable
private fun FirebaseSetupNeeded() {
    FrostBackground {
        Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            EmptyState(
                "Firebase isn't connected yet",
                "Add your google-services.json to android/app/ and rebuild. See docs/android/03-FIREBASE-PLAN.md for the 4 steps.",
            )
        }
    }
}
