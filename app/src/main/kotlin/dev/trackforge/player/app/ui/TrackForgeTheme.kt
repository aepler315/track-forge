package dev.trackforge.player.app.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import dev.trackforge.player.core.settings.ThemeSettings
import dev.trackforge.player.core.settings.ThemeSpec

/**
 * §18.8 [R18.8-01] app theme from the §19.8 rows `ui.theme`, `ui.amoled` and `ui.dynamicColor`
 * (BN-265). The registry defaults are the initial values, so first composition matches a fresh
 * install without waiting for the database.
 */
@Composable
fun TrackForgeTheme(settings: SettingsRepository, content: @Composable () -> Unit) {
    val theme by settings.observeValue(SettingsKeys.THEME).collectAsState(initial = "system")
    val amoled by settings.observeValue(SettingsKeys.AMOLED).collectAsState(initial = "false")
    val dynamic by settings.observeValue(SettingsKeys.DYNAMIC_COLOR).collectAsState(initial = "true")
    val spec = ThemeSettings.resolve(theme, amoled, dynamic, isSystemInDarkTheme(), Build.VERSION.SDK_INT)
    MaterialTheme(colorScheme = colorScheme(spec), content = content)
}

@Composable
private fun colorScheme(spec: ThemeSpec): ColorScheme {
    val base = if (spec.dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val context = LocalContext.current
        if (spec.dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (spec.dark) darkColorScheme() else lightColorScheme()
    }
    return if (spec.amoled) trueBlack(base) else base
}

/** AMOLED variant of a dark scheme: black background and base surfaces, containers kept. */
internal fun trueBlack(scheme: ColorScheme): ColorScheme = scheme.copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
)
