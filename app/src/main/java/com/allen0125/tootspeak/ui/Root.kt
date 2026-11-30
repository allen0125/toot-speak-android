package com.allen0125.tootspeak.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.allen0125.tootspeak.AppContainer
import com.allen0125.tootspeak.ui.activity.ActivityScreen
import com.allen0125.tootspeak.ui.importing.ImportScreen
import com.allen0125.tootspeak.ui.library.LibraryScreen
import com.allen0125.tootspeak.ui.settings.AISettingsScreen
import com.allen0125.tootspeak.ui.settings.LicensesScreen
import com.allen0125.tootspeak.ui.settings.PrivacyScreen
import com.allen0125.tootspeak.ui.settings.SettingsScreen
import com.allen0125.tootspeak.ui.settings.SpeechSettingsScreen
import com.allen0125.tootspeak.ui.studio.StudioScreen
import com.allen0125.tootspeak.ui.vocab.VocabularyScreen
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided") }

/** Where to go on launch (debug intent extras). */
data class LaunchRequest(val tab: String?, val open: String?, val lessonID: String?, val stage: String?)

@Serializable object MainRoute
@Serializable data class StudioRoute(val lessonID: String, val stage: String? = null)
@Serializable object ImportRoute
@Serializable object SettingsRoute
@Serializable object AISettingsRoute
@Serializable object SpeechSettingsRoute
@Serializable object PrivacyRoute
@Serializable object LicensesRoute

enum class MainTab(val label: String, val icon: ImageVector) {
    STUDIO("精修", Icons.AutoMirrored.Outlined.LibraryBooks),
    ACTIVITY("足迹", Icons.Outlined.Insights),
    VAULT("词本", Icons.Outlined.BookmarkBorder),
}

@Composable
fun TootSpeakRoot(launch: StateFlow<LaunchRequest?>) {
    val nav = rememberNavController()
    var tab by rememberSaveable { mutableStateOf(MainTab.STUDIO) }
    val container = LocalAppContainer.current
    val request by launch.collectAsStateWithLifecycle()

    LaunchedEffect(request) {
        val r = request ?: return@LaunchedEffect
        when (r.tab) {
            "activity" -> tab = MainTab.ACTIVITY
            "vault" -> tab = MainTab.VAULT
            "studio" -> tab = MainTab.STUDIO
        }
        when (r.open) {
            "settings" -> nav.navigate(SettingsRoute)
            "ai" -> nav.navigate(AISettingsRoute)
            "speech" -> nav.navigate(SpeechSettingsRoute)
            "import" -> nav.navigate(ImportRoute)
            "privacy" -> nav.navigate(PrivacyRoute)
        }
        r.lessonID?.let { wanted ->
            val lessons = container.library.current.lessons
            val id = if (wanted == "first") lessons.firstOrNull()?.id else lessons.firstOrNull { it.id == wanted }?.id
            if (id != null) nav.navigate(StudioRoute(id, r.stage))
        }
    }

    NavHost(navController = nav, startDestination = MainRoute) {
        composable<MainRoute> {
            NavigationSuiteScaffold(
                navigationSuiteItems = {
                    MainTab.entries.forEach { t ->
                        item(
                            selected = tab == t,
                            onClick = { tab = t },
                            icon = { Icon(t.icon, contentDescription = null) },
                            label = { Text(t.label) },
                        )
                    }
                },
            ) {
                when (tab) {
                    MainTab.STUDIO -> LibraryScreen(
                        onOpenLesson = { nav.navigate(StudioRoute(it)) },
                        onImport = { nav.navigate(ImportRoute) },
                        onSettings = { nav.navigate(SettingsRoute) },
                        onAISettings = { nav.navigate(AISettingsRoute) },
                    )
                    MainTab.ACTIVITY -> ActivityScreen(onSettings = { nav.navigate(SettingsRoute) })
                    MainTab.VAULT -> VocabularyScreen(onSettings = { nav.navigate(SettingsRoute) })
                }
            }
        }
        composable<StudioRoute> { entry ->
            val route = entry.toRoute<StudioRoute>()
            StudioScreen(
                lessonID = route.lessonID,
                initialStage = route.stage,
                onBack = { nav.popBackStack() },
                onAISettings = { nav.navigate(AISettingsRoute) },
            )
        }
        composable<ImportRoute> {
            ImportScreen(onDone = { nav.popBackStack() }, onAISettings = { nav.navigate(AISettingsRoute) })
        }
        composable<SettingsRoute> {
            SettingsScreen(
                onBack = { nav.popBackStack() },
                onAI = { nav.navigate(AISettingsRoute) },
                onSpeech = { nav.navigate(SpeechSettingsRoute) },
                onPrivacy = { nav.navigate(PrivacyRoute) },
                onLicenses = { nav.navigate(LicensesRoute) },
            )
        }
        composable<AISettingsRoute> { AISettingsScreen(onBack = { nav.popBackStack() }) }
        composable<SpeechSettingsRoute> { SpeechSettingsScreen(onBack = { nav.popBackStack() }) }
        composable<PrivacyRoute> { PrivacyScreen(onBack = { nav.popBackStack() }) }
        composable<LicensesRoute> { LicensesScreen(onBack = { nav.popBackStack() }) }
    }
}
