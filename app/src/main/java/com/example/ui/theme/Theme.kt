package com.example.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.model.ThemeMode
import com.example.util.SongDynamicPalette

private val PulseDarkColorScheme = darkColorScheme(
    primary = YtmCrimson,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF420010),
    onPrimaryContainer = Color(0xFFFFD9DE),
    secondary = YtmTextPrimaryDark,
    onSecondary = YtmBlack,
    secondaryContainer = YtmDarkSurfaceElevated,
    onSecondaryContainer = YtmTextPrimaryDark,
    tertiary = YtmAccentBlue,
    onTertiary = YtmBlack,
    background = YtmBlack,
    onBackground = YtmTextPrimaryDark,
    surface = YtmDarkBackground,
    onSurface = YtmTextPrimaryDark,
    surfaceVariant = YtmDarkSurfaceElevated,
    onSurfaceVariant = YtmTextSecondaryDark,
    surfaceContainerLow = YtmDarkSurface,
    surfaceContainer = YtmDarkSurfaceElevated,
    surfaceContainerHigh = YtmDarkSurfaceHighest,
    surfaceContainerHighest = Color(0xFF36363E),
    outline = YtmOutlineDark,
    error = Color(0xFFFF5555),
    onError = Color.White
)

private val PulseLightColorScheme = lightColorScheme(
    primary = YtmCrimsonLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFD9DE),
    onPrimaryContainer = Color(0xFF40000D),
    secondary = YtmTextPrimaryLight,
    onSecondary = Color.White,
    secondaryContainer = YtmLightSurfaceElevated,
    onSecondaryContainer = YtmTextPrimaryLight,
    tertiary = Color(0xFF065FD4),
    onTertiary = Color.White,
    background = YtmLightBackground,
    onBackground = YtmTextPrimaryLight,
    surface = YtmLightSurface,
    onSurface = YtmTextPrimaryLight,
    surfaceVariant = YtmLightSurfaceElevated,
    onSurfaceVariant = YtmTextSecondaryLight,
    surfaceContainerLow = YtmLightSurface,
    surfaceContainer = YtmLightSurfaceElevated,
    surfaceContainerHigh = YtmLightSurfaceHighest,
    surfaceContainerHighest = Color(0xFFD9D9E1),
    outline = YtmOutlineLight,
    error = Color(0xFFBA1A1A),
    onError = Color.White
)

private val PulseDynamicFallbackDarkScheme = darkColorScheme(
    primary = Color(0xFF9AC5C8),
    onPrimary = Color(0xFF0B1F21),
    primaryContainer = Color(0xFF2C4244),
    onPrimaryContainer = Color(0xFFD6EEF0),
    secondary = Color(0xFFD2E5E7),
    onSecondary = Color(0xFF142729),
    secondaryContainer = Color(0xFF283739),
    onSecondaryContainer = Color(0xFFDDEAEB),
    tertiary = Color(0xFF8CD3E8),
    onTertiary = Color(0xFF0A2229),
    background = Color(0xFF151D1E),
    onBackground = Color(0xFFF2F6F6),
    surface = Color(0xFF1A2426),
    onSurface = Color(0xFFF2F6F6),
    surfaceVariant = Color(0xFF253234),
    onSurfaceVariant = Color(0xFFB3C2C4),
    surfaceContainerLow = Color(0xFF1B2527),
    surfaceContainer = Color(0xFF243133),
    surfaceContainerHigh = Color(0xFF2F3F42),
    surfaceContainerHighest = Color(0xFF3C4E52),
    outline = Color(0xFF4A5E61),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005)
)

private val PulseDynamicFallbackLightScheme = lightColorScheme(
    primary = Color(0xFF0B57D0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),
    secondary = Color(0xFF00639B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC2E7FF),
    onSecondaryContainer = Color(0xFF001D35),
    tertiary = Color(0xFF146C2E),
    onTertiary = Color.White,
    background = Color(0xFFF6F9FE),
    onBackground = Color(0xFF121821),
    surface = Color(0xFFFDFEFF),
    onSurface = Color(0xFF121821),
    surfaceVariant = Color(0xFFE8EEF8),
    onSurfaceVariant = Color(0xFF455061),
    surfaceContainerLow = Color(0xFFF1F5FC),
    surfaceContainer = Color(0xFFE9EFF9),
    surfaceContainerHigh = Color(0xFFDFE7F4),
    outline = Color(0xFFC5D0E0),
    error = Color(0xFFBA1A1A),
    onError = Color.White
)

private fun SongDynamicPalette.toDarkColorScheme(): ColorScheme = darkColorScheme(
    primary = accentColor,
    onPrimary = onAccentColor,
    primaryContainer = primaryContainerDark,
    onPrimaryContainer = onPrimaryContainerDark,
    secondary = Color(0xFFF0F4F5),
    onSecondary = backdropBottomDark,
    secondaryContainer = surfaceContainerDark,
    onSecondaryContainer = Color(0xFFF2F6F7),
    tertiary = accentColor,
    onTertiary = onAccentColor,
    background = backdropBottomDark,
    onBackground = Color(0xFFF5F8F8),
    surface = surfaceDark,
    onSurface = Color(0xFFF5F8F8),
    surfaceVariant = surfaceContainerDark,
    onSurfaceVariant = Color(0xFFBFCBCE),
    surfaceContainerLow = surfaceContainerLowDark,
    surfaceContainer = surfaceContainerDark,
    surfaceContainerHigh = surfaceContainerHighDark,
    surfaceContainerHighest = surfaceContainerHighestDark,
    outline = outlineDark,
    error = Color(0xFFFF7B7B),
    onError = Color.White
)

private fun SongDynamicPalette.toLightColorScheme(): ColorScheme = lightColorScheme(
    primary = accentColorLight,
    onPrimary = Color.White,
    primaryContainer = primaryContainerLight,
    onPrimaryContainer = onPrimaryContainerLight,
    secondary = Color(0xFF1C2628),
    onSecondary = Color.White,
    secondaryContainer = surfaceContainerLight,
    onSecondaryContainer = Color(0xFF161D1E),
    tertiary = accentColorLight,
    onTertiary = Color.White,
    background = backgroundLight,
    onBackground = Color(0xFF141A1C),
    surface = surfaceLight,
    onSurface = Color(0xFF141A1C),
    surfaceVariant = surfaceContainerLight,
    onSurfaceVariant = Color(0xFF4A5558),
    surfaceContainerLow = surfaceContainerLowLight,
    surfaceContainer = surfaceContainerLight,
    surfaceContainerHigh = surfaceContainerHighLight,
    surfaceContainerHighest = surfaceContainerHighLight,
    outline = outlineLight,
    error = Color(0xFFBA1A1A),
    onError = Color.White
)

val PulseShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun PulseStreamTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    songPalette: SongDynamicPalette? = null,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> systemDark
        // When a song thumbnail palette is active, commit to its cohesive dark-tinted player aesthetic
        // unless no song is loaded and the system is in light mode.
        ThemeMode.DYNAMIC -> if (songPalette != null) true else systemDark
    }
    val context = LocalContext.current
    val targetScheme = when (themeMode) {
        ThemeMode.DYNAMIC -> {
            if (songPalette != null) {
                if (useDark) songPalette.toDarkColorScheme() else songPalette.toLightColorScheme()
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                if (useDark) PulseDynamicFallbackDarkScheme else PulseDynamicFallbackLightScheme
            }
        }
        ThemeMode.DARK -> PulseDarkColorScheme
        ThemeMode.LIGHT -> PulseLightColorScheme
        ThemeMode.SYSTEM -> if (useDark) PulseDarkColorScheme else PulseLightColorScheme
    }

    val animatedScheme = animateColorScheme(targetScheme)

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !useDark
                controller.isAppearanceLightNavigationBars = !useDark
            }
        }
    }

    MaterialTheme(
        colorScheme = animatedScheme,
        typography = PulseTypography,
        shapes = PulseShapes,
        content = content
    )
}

@Composable
private fun animateColorScheme(target: ColorScheme): ColorScheme {
    val spec = tween<Color>(durationMillis = 480)
    val primary by animateColorAsState(target.primary, spec, label = "c_primary")
    val onPrimary by animateColorAsState(target.onPrimary, spec, label = "c_onPrimary")
    val primaryContainer by animateColorAsState(target.primaryContainer, spec, label = "c_primaryContainer")
    val onPrimaryContainer by animateColorAsState(target.onPrimaryContainer, spec, label = "c_onPrimaryContainer")
    val secondary by animateColorAsState(target.secondary, spec, label = "c_secondary")
    val onSecondary by animateColorAsState(target.onSecondary, spec, label = "c_onSecondary")
    val secondaryContainer by animateColorAsState(target.secondaryContainer, spec, label = "c_secondaryContainer")
    val onSecondaryContainer by animateColorAsState(target.onSecondaryContainer, spec, label = "c_onSecondaryContainer")
    val tertiary by animateColorAsState(target.tertiary, spec, label = "c_tertiary")
    val onTertiary by animateColorAsState(target.onTertiary, spec, label = "c_onTertiary")
    val background by animateColorAsState(target.background, spec, label = "c_background")
    val onBackground by animateColorAsState(target.onBackground, spec, label = "c_onBackground")
    val surface by animateColorAsState(target.surface, spec, label = "c_surface")
    val onSurface by animateColorAsState(target.onSurface, spec, label = "c_onSurface")
    val surfaceVariant by animateColorAsState(target.surfaceVariant, spec, label = "c_surfaceVariant")
    val onSurfaceVariant by animateColorAsState(target.onSurfaceVariant, spec, label = "c_onSurfaceVariant")
    val surfaceContainerLow by animateColorAsState(target.surfaceContainerLow, spec, label = "c_scl")
    val surfaceContainer by animateColorAsState(target.surfaceContainer, spec, label = "c_sc")
    val surfaceContainerHigh by animateColorAsState(target.surfaceContainerHigh, spec, label = "c_sch")
    val surfaceContainerHighest by animateColorAsState(target.surfaceContainerHighest, spec, label = "c_schst")
    val outline by animateColorAsState(target.outline, spec, label = "c_outline")

    return target.copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onTertiary,
        background = background,
        onBackground = onBackground,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = onSurfaceVariant,
        surfaceContainerLow = surfaceContainerLow,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest,
        outline = outline
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
