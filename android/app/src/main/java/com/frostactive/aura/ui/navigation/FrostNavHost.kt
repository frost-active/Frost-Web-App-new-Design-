package com.frostactive.aura.ui.navigation

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.frostactive.aura.domain.habit.HabitKind
import com.frostactive.aura.feature.challenges.*
import com.frostactive.aura.feature.dashboard.HomeScreen
import com.frostactive.aura.feature.device.*
import com.frostactive.aura.feature.habits.HabitEditorScreen
import com.frostactive.aura.feature.habits.HabitsScreen
import com.frostactive.aura.feature.onboarding.SetupScreen
import com.frostactive.aura.feature.profile.ProfileScreen
import com.frostactive.aura.feature.stats.*
import com.frostactive.aura.ui.components.FrostBackground
import com.frostactive.aura.ui.theme.Frost

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val Tabs = listOf(
    Tab(Routes.HOME, "Home", Icons.Filled.Home),
    Tab(Routes.HABITS, "Habits", Icons.Filled.Spa),
    Tab(Routes.INSIGHTS, "Insights", Icons.Filled.Insights),
    Tab(Routes.CHALLENGES, "Together", Icons.Filled.EmojiEvents),
    Tab(Routes.DEVICE, "Device", Icons.Filled.Bluetooth),
)

@Composable
fun FrostMainScaffold(setupPending: Boolean = false, onSetupDone: () -> Unit = {}) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val showBar = route in Routes.TABS

    FrostBackground {
        Scaffold(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (showBar) NavigationBar(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = .96f), tonalElevation = 0.dp) {
                    Tabs.forEach { t ->
                        NavigationBarItem(
                            selected = backStack?.destination?.hierarchy?.any { it.route == t.route } == true,
                            onClick = { nav.navigate(t.route) { popUpTo(nav.graph.findStartDestination().id) { saveState = true }; launchSingleTop = true; restoreState = true } },
                            icon = { Icon(t.icon, t.label) }, label = { Text(t.label, style = MaterialTheme.typography.labelSmall) },
                            colors = NavigationBarItemDefaults.colors(selectedIconColor = MaterialTheme.colorScheme.onPrimary, indicatorColor = MaterialTheme.colorScheme.primary, selectedTextColor = Frost.colors.gold),
                        )
                    }
                }
            },
        ) { padding ->
            FrostNavHost(nav, snackbar, onSetupDone, Modifier.padding(bottom = padding.calculateBottomPadding()))
        }
    }
    var setupShown by rememberSaveable { mutableStateOf(false) }   // once only, also when the phone is rotated on a later screen
    LaunchedEffect(Unit) { if (setupPending && !setupShown) { setupShown = true; nav.navigate(Routes.SETUP) { launchSingleTop = true } } }
}

@Composable
private fun FrostNavHost(nav: NavHostController, snackbar: SnackbarHostState, onSetupDone: () -> Unit, modifier: Modifier) {
    fun tab(route: String) { nav.navigate(route) { popUpTo(nav.graph.findStartDestination().id) { saveState = true }; launchSingleTop = true; restoreState = true } }
    NavHost(nav, startDestination = Routes.HOME, modifier = modifier) {
        composable(Routes.HOME) {
            HomeScreen(onProfile = { nav.navigate(Routes.PROFILE) }, onDevice = { tab(Routes.DEVICE) }, onHabits = { tab(Routes.HABITS) }, onHydration = { nav.navigate(Routes.HYDRATION) },
                onChallenges = { tab(Routes.CHALLENGES) }, onHabitClick = { nav.navigate(Routes.habitEdit(it)) })
        }
        composable(Routes.HABITS) { HabitsScreen(onEdit = { nav.navigate(Routes.habitEdit(it)) }, onConnect = { tab(Routes.DEVICE) }, snackbar = snackbar) }
        composable(Routes.INSIGHTS) {
            InsightsScreen(onOpenCategory = { k -> if (k == HabitKind.WATER) nav.navigate(Routes.HYDRATION) else nav.navigate(Routes.wellness(k.name)) },
                onReports = { nav.navigate(Routes.REPORTS) }, onAchievements = { nav.navigate(Routes.ACHIEVEMENTS) }, onHydration = { nav.navigate(Routes.HYDRATION) })
        }
        composable(Routes.CHALLENGES) { ChallengesScreen(onNew = { nav.navigate(Routes.CHALLENGE_NEW) }, onOpen = { nav.navigate(Routes.challenge(it)) }, snackbar = snackbar) }
        composable(Routes.DEVICE) { DeviceScreen(onScan = { nav.navigate(Routes.SCAN) }, onOpen = { nav.navigate(it) }, snackbar = snackbar) }

        composable(Routes.HABIT_EDIT, listOf(navArgument("id") { type = NavType.StringType })) { e ->
            HabitEditorScreen(e.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() })
        }
        composable(Routes.HYDRATION) { HydrationScreen(onBack = { nav.popBackStack() }, onEdit = { nav.navigate(Routes.habitEdit("water")) }, snackbar = snackbar) }
        composable(Routes.WELLNESS, listOf(navArgument("kind") { type = NavType.StringType })) { e ->
            val kind = runCatching { HabitKind.valueOf(e.arguments?.getString("kind").orEmpty()) }.getOrDefault(HabitKind.STRETCH)
            WellnessScreen(kind, onBack = { nav.popBackStack() }, onEdit = { nav.navigate(Routes.habitEdit(it)) })
        }
        composable(Routes.REPORTS) { ReportsScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.ACHIEVEMENTS) { AchievementsScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.CHALLENGE_NEW) { NewChallengeScreen(onBack = { nav.popBackStack() }, onDone = { nav.popBackStack() }) }
        composable(Routes.CHALLENGE_DETAIL, listOf(navArgument("id") { type = NavType.StringType })) { e ->
            ChallengeDetailScreen(e.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() })
        }
        composable(Routes.PROFILE) { ProfileScreen(onBack = { nav.popBackStack() }) }

        composable(Routes.SETUP) {
            SetupScreen(onScan = { nav.navigate(Routes.SCAN) }, onFinished = { onSetupDone(); nav.popBackStack(Routes.SETUP, inclusive = true); tab(Routes.HABITS) }, snackbar = snackbar)
        }
        composable(Routes.SCAN) { ScanScreen(onBack = { nav.popBackStack() }, onConnected = { nav.popBackStack() }) }
        composable(Routes.RENAME) { RenameScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.AUDIO) { AudioScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.SOUNDS) { SoundsScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.BOTTLE) { BottleScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.WIFI) { WifiScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.OTA) { OtaScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.ADVANCED) { AdvancedScreen(onBack = { nav.popBackStack() }) }
    }
}
