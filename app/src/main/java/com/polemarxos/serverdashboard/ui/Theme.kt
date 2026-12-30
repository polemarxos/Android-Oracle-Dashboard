package com.polemarxos.serverdashboard.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.polemarxos.serverdashboard.data.ThemeMode

// From the icon: navy rack, cyan pulse, green and orange lamps.
val Navy = Color(0xFF16223A)
val Pulse = Color(0xFF3FC1FF)
val Alarm = Color(0xFFFF8A80)
val Lamp = Color(0xFF3FD07F)

private val Light = lightColorScheme(
    primary = Color(0xFF1C5FB8), onPrimary = Color.White, primaryContainer = Color(0xFFD8E6FB), onPrimaryContainer = Color(0xFF0A2A57),
    secondary = Color(0xFF4C5E7A), secondaryContainer = Color(0xFFDCE5F2), onSecondaryContainer = Color(0xFF14233C),
    tertiary = Color(0xFF8A5A00), onTertiary = Color.White, error = Color(0xFFC0232D), errorContainer = Color(0xFFFBE0E1), onErrorContainer = Color(0xFF5A0A10),
    background = Color(0xFFF1F4F8), surface = Color(0xFFF1F4F8), onSurface = Color(0xFF1A2333), onSurfaceVariant = Color(0xFF55627A),
    surfaceVariant = Color(0xFFDDE4EE), outline = Color(0xFF8390A6), outlineVariant = Color(0xFFD3DBE7),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFBFCFE), surfaceContainer = Color(0xFFE9EEF5), surfaceContainerHigh = Color(0xFFF7F9FC), surfaceContainerHighest = Color(0xFFDDE4EE),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF7CCBFF), onPrimary = Color(0xFF00304D), primaryContainer = Color(0xFF1D4468), onPrimaryContainer = Color(0xFFD3EBFF),
    secondary = Color(0xFFB4C3DC), secondaryContainer = Color(0xFF2B3B58), onSecondaryContainer = Color(0xFFDCE5F6),
    tertiary = Color(0xFFFFC46B), onTertiary = Color(0xFF452B00), error = Color(0xFFFF9A93), onError = Color(0xFF5A0A10), errorContainer = Color(0xFF5B1F26), onErrorContainer = Color(0xFFFFDAD7),
    background = Color(0xFF0D1524), surface = Color(0xFF0D1524), onSurface = Color(0xFFE3E9F3), onSurfaceVariant = Color(0xFFA9B6CC),
    surfaceVariant = Color(0xFF2A3850), outline = Color(0xFF75839C), outlineVariant = Color(0xFF2A3850),
    surfaceContainerLowest = Color(0xFF172136), surfaceContainerLow = Color(0xFF131C2E), surfaceContainer = Color(0xFF131C2E), surfaceContainerHigh = Color(0xFF1C2840), surfaceContainerHighest = Color(0xFF2A3850),
)

@Composable
fun DashboardTheme(mode: ThemeMode, dynamic: Boolean, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
    val context = LocalContext.current
    MaterialTheme(
        colorScheme = when {
            dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            dark -> Dark
            else -> Light
        }, content = content,
    )
}
