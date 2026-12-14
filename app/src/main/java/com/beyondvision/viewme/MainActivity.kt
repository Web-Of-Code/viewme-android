package com.beyondvision.viewme

import android.graphics.Color as AndroidColor
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color

class MainActivity : ComponentActivity() {
    /** The language chosen in settings (the activity is recreated when it changes). */
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(Settings.localized(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Settings.init(this)
        GalleryRepository.init(this)
        setContent { ThemedApp { GalleryScreen() } }
    }

    override fun onStart() {
        super.onStart()
        // Picks up files added while the app was away, and access changed in system settings or the picker.
        GalleryRepository.start()
    }
}

/** The chosen theme around [content], with status and navigation bar icons to match. */
@Composable
fun ThemedApp(content: @Composable () -> Unit) {
    val activity = androidx.activity.compose.LocalActivity.current as? ComponentActivity
    val theme = Settings.theme
    val dark = Settings.isDark(theme, isSystemInDarkTheme())
    val style = if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT)
    else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
    LaunchedEffect(dark) { activity?.enableEdgeToEdge(style, style) }
    ViewTheme(theme, dark, content)
}

/**
 * The themes: Light and Dark with the Windows ViewME blue (#4B5CFF), and ViewME, a dark theme in the Windows
 * app's navy (#1A1846, #232651) with its blue and lavender text (#E8ECFF). System picks Light or Dark.
 */
@Composable
fun ViewTheme(theme: AppTheme, dark: Boolean, content: @Composable () -> Unit) {
    val scheme = if (theme == AppTheme.ViewME) darkColorScheme(
        primary = Color(0xFF8C98FF),
        onPrimary = Color(0xFF0E1260),
        secondaryContainer = Color(0xFF34397A),
        onSecondaryContainer = Color(0xFFE8ECFF),
        background = Color(0xFF141238),
        surface = Color(0xFF141238),
        surfaceContainer = Color(0xFF1A1846),
        surfaceContainerHigh = Color(0xFF232651),
        surfaceContainerHighest = Color(0xFF2C2F5E),
        surfaceContainerLow = Color(0xFF171541),
        surfaceVariant = Color(0xFF2A2C5A),
        onBackground = Color(0xFFE8ECFF),
        onSurface = Color(0xFFE8ECFF),
        onSurfaceVariant = Color(0xFFB8BFE8),
        outline = Color(0xFF8A8FC0),
        outlineVariant = Color(0xFF4A4D78),
    ) else if (dark) darkColorScheme(
        primary = Color(0xFF8A96FF),
        onPrimary = Color(0xFF0E1260),
        secondaryContainer = Color(0xFF2A2F6B),
        onSecondaryContainer = Color(0xFFE0E2FF),
        background = Color(0xFF121216),
        surface = Color(0xFF121216),
        surfaceContainer = Color(0xFF1C1C22),
        surfaceContainerHigh = Color(0xFF26262D),
        surfaceContainerHighest = Color(0xFF2F2F37),
        surfaceVariant = Color(0xFF2A2A31),
        onBackground = Color(0xFFF1F1F5),
        onSurface = Color(0xFFF1F1F5),
        onSurfaceVariant = Color(0xFF9A9AA6),
    ) else lightColorScheme(
        primary = Color(0xFF3443E0),
        onPrimary = Color.White,
        secondaryContainer = Color(0xFFE0E2FF),
        onSecondaryContainer = Color(0xFF0E1260),
        background = Color(0xFFF8F8FB),
        surface = Color(0xFFF8F8FB),
        surfaceContainer = Color(0xFFFFFFFF),
        surfaceContainerHigh = Color(0xFFEEEEF3),
        surfaceContainerHighest = Color(0xFFE7E7EE),
        surfaceVariant = Color(0xFFE5E5EC),
        onSurfaceVariant = Color(0xFF5E5E6A),
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
