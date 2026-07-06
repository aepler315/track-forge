package dev.trackforge.player.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import dev.trackforge.player.feature.folders.RootsScreen
import dev.trackforge.player.feature.nowplaying.NowPlayingScreen
import dev.trackforge.player.feature.queue.QueueScreen
import dev.trackforge.player.feature.settings.SettingsScreen
import dev.trackforge.player.feature.songs.SongsScreen

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    TrackForgeNavHost()
                }
            }
        }
    }
}

private enum class TopLevelDestination(val route: String, val label: String) {
    Folders("folders", "Folders"),
    Songs("songs", "Songs"),
    NowPlaying("nowplaying", "Now Playing"),
    Queue("queue", "Queue"),
    Settings("settings", "Settings"),
}

@Composable
private fun TrackForgeNavHost() {
    val navController = rememberNavController()

    Scaffold(
        bottomBar = {
            NavigationBar {
                val backStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = backStackEntry?.destination?.route
                TopLevelDestination.entries.forEach { destination ->
                    NavigationBarItem(
                        selected = currentRoute == destination.route,
                        onClick = {
                            navController.navigate(destination.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            val icon = when (destination) {
                                TopLevelDestination.Folders -> Icons.Filled.Folder
                                TopLevelDestination.Songs -> Icons.Filled.LibraryMusic
                                TopLevelDestination.NowPlaying -> Icons.Filled.PlayCircle
                                TopLevelDestination.Queue -> Icons.AutoMirrored.Filled.QueueMusic
                                TopLevelDestination.Settings -> Icons.Filled.Settings
                            }
                            Icon(icon, contentDescription = destination.label)
                        },
                        label = { Text(destination.label) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = TopLevelDestination.Folders.route,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            composable(TopLevelDestination.Folders.route) { RootsScreen() }
            composable(TopLevelDestination.Songs.route) { SongsScreen() }
            composable(TopLevelDestination.NowPlaying.route) { NowPlayingScreen() }
            composable(TopLevelDestination.Queue.route) { QueueScreen() }
            composable(TopLevelDestination.Settings.route) { SettingsScreen() }
        }
    }
}
