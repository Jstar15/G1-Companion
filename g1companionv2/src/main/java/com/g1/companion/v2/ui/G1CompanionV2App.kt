package com.g1.companion.v2.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.g1.companion.v2.ui.screens.HomeScreen
import com.g1.companion.v2.ui.screens.SettingsScreen
import com.g1.companion.v2.ui.screens.TranslationScreen
import com.g1.companion.v2.viewmodel.HomeViewModel
import com.g1.companion.v2.viewmodel.SettingsViewModel
import com.g1.companion.v2.viewmodel.TranslationViewModel

@Composable
fun G1CompanionV2App() {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = "home"
    ) {
        composable("home") {
            val homeViewModel: HomeViewModel = viewModel()
            HomeScreen(
                viewModel = homeViewModel,
                onNavigateToTranslation = { navController.navigate("translation") },
                onNavigateToSettings = { navController.navigate("settings") }
            )
        }
        composable("translation") {
            val translationViewModel: TranslationViewModel = viewModel()
            TranslationScreen(
                viewModel = translationViewModel,
                onNavigateToSettings = { navController.navigate("settings") }
            )
        }
        composable("settings") {
            val settingsViewModel: SettingsViewModel = viewModel()
            SettingsScreen(
                viewModel = settingsViewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }
    }
}
