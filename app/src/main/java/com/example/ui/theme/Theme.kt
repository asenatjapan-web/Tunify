package com.example.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.example.util.AppLanguage

enum class TunifyAppTheme(
    val storageKey: String,
    val primaryPreviewColor: Color,
    val secondaryPreviewColor: Color,
    val surfacePreviewColor: Color,
    val baseBackgroundColor: Color
) {
    SPOTIFY_OBSIDIAN(
        storageKey = "spotify_obsidian",
        primaryPreviewColor = ObsidianPrimary,
        secondaryPreviewColor = ObsidianSecondary,
        surfacePreviewColor = TunifyDarkSurfaceContainer,
        baseBackgroundColor = TunifyDarkBackground
    ),
    ROYAL_VIOLET(
        storageKey = "royal_violet",
        primaryPreviewColor = VioletPrimary,
        secondaryPreviewColor = VioletSecondary,
        surfacePreviewColor = TunifyDarkSurfaceContainer,
        baseBackgroundColor = TunifyDarkBackground
    ),
    MIDNIGHT_CYAN(
        storageKey = "midnight_cyan",
        primaryPreviewColor = CyanPrimary,
        secondaryPreviewColor = CyanSecondary,
        surfacePreviewColor = MidnightSurfaceContainer,
        baseBackgroundColor = MidnightBackground
    );

    companion object {
        fun fromStorageKey(key: String?): TunifyAppTheme {
            return entries.firstOrNull { it.storageKey == key } ?: ROYAL_VIOLET
        }
    }
}

val LocalTunifyAppTheme = staticCompositionLocalOf { TunifyAppTheme.ROYAL_VIOLET }

private val SpotifyObsidianColorScheme = darkColorScheme(
    primary = ObsidianPrimary,
    onPrimary = Color.Black,
    primaryContainer = ObsidianPrimaryContainer,
    onPrimaryContainer = ObsidianOnPrimaryContainer,
    secondary = ObsidianSecondary,
    onSecondary = Color.Black,
    secondaryContainer = ObsidianSecondaryContainer,
    onSecondaryContainer = ObsidianOnSecondaryContainer,
    tertiary = ObsidianSecondary,
    onTertiary = Color.Black,
    background = TunifyDarkBackground,
    onBackground = TextPrimary,
    surface = TunifyDarkBackground,
    onSurface = TextPrimary,
    surfaceVariant = TunifyDarkSurfaceVariant,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = TunifyDarkBackground,
    surfaceContainerLow = TunifyDarkSurface,
    surfaceContainer = TunifyDarkSurfaceContainer,
    surfaceContainerHigh = TunifyDarkSurfaceVariant,
    surfaceContainerHighest = TunifyDarkSurfaceHighest,
    outline = BorderOutline,
    outlineVariant = Color(0xFF262626),
    error = TunifyError,
    onError = Color.White,
    errorContainer = TunifyErrorContainer,
    onErrorContainer = TunifyOnErrorContainer
)

private val RoyalVioletColorScheme = darkColorScheme(
    primary = VioletPrimary,
    onPrimary = Color.White,
    primaryContainer = VioletPrimaryContainer,
    onPrimaryContainer = VioletOnPrimaryContainer,
    secondary = VioletSecondary,
    onSecondary = Color.White,
    secondaryContainer = VioletSecondaryContainer,
    onSecondaryContainer = VioletOnSecondaryContainer,
    tertiary = VioletTertiary,
    onTertiary = Color.White,
    background = TunifyDarkBackground,
    onBackground = TextPrimary,
    surface = TunifyDarkBackground,
    onSurface = TextPrimary,
    surfaceVariant = TunifyDarkSurfaceVariant,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = TunifyDarkBackground,
    surfaceContainerLow = TunifyDarkSurface,
    surfaceContainer = TunifyDarkSurfaceContainer,
    surfaceContainerHigh = TunifyDarkSurfaceVariant,
    surfaceContainerHighest = TunifyDarkSurfaceHighest,
    outline = BorderOutline,
    outlineVariant = Color(0xFF262626),
    error = TunifyError,
    onError = Color.White,
    errorContainer = TunifyErrorContainer,
    onErrorContainer = TunifyOnErrorContainer
)

private val MidnightCyanColorScheme = darkColorScheme(
    primary = CyanPrimary,
    onPrimary = Color.Black,
    primaryContainer = CyanPrimaryContainer,
    onPrimaryContainer = CyanOnPrimaryContainer,
    secondary = CyanSecondary,
    onSecondary = Color.Black,
    secondaryContainer = CyanSecondaryContainer,
    onSecondaryContainer = CyanOnSecondaryContainer,
    tertiary = CyanTertiary,
    onTertiary = Color.Black,
    background = MidnightBackground,
    onBackground = TextPrimary,
    surface = MidnightBackground,
    onSurface = TextPrimary,
    surfaceVariant = MidnightSurfaceVariant,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = MidnightBackground,
    surfaceContainerLow = MidnightSurface,
    surfaceContainer = MidnightSurfaceContainer,
    surfaceContainerHigh = MidnightSurfaceVariant,
    surfaceContainerHighest = MidnightSurfaceHighest,
    outline = MidnightOutline,
    outlineVariant = MidnightOutline,
    error = TunifyError,
    onError = Color.White,
    errorContainer = TunifyErrorContainer,
    onErrorContainer = TunifyOnErrorContainer
)

fun colorSchemeForTheme(appTheme: TunifyAppTheme): ColorScheme {
    return when (appTheme) {
        TunifyAppTheme.SPOTIFY_OBSIDIAN -> SpotifyObsidianColorScheme
        TunifyAppTheme.ROYAL_VIOLET -> RoyalVioletColorScheme
        TunifyAppTheme.MIDNIGHT_CYAN -> MidnightCyanColorScheme
    }
}

@Composable
private fun rememberAnimatedColorScheme(target: ColorScheme): ColorScheme {
    val animSpec = tween<Color>(durationMillis = 360, easing = FastOutSlowInEasing)
    val primary by animateColorAsState(target.primary, animSpec, label = "themePrimary")
    val onPrimary by animateColorAsState(target.onPrimary, animSpec, label = "themeOnPrimary")
    val primaryContainer by animateColorAsState(target.primaryContainer, animSpec, label = "themePrimaryContainer")
    val onPrimaryContainer by animateColorAsState(target.onPrimaryContainer, animSpec, label = "themeOnPrimaryContainer")
    val secondary by animateColorAsState(target.secondary, animSpec, label = "themeSecondary")
    val onSecondary by animateColorAsState(target.onSecondary, animSpec, label = "themeOnSecondary")
    val secondaryContainer by animateColorAsState(target.secondaryContainer, animSpec, label = "themeSecondaryContainer")
    val onSecondaryContainer by animateColorAsState(target.onSecondaryContainer, animSpec, label = "themeOnSecondaryContainer")
    val tertiary by animateColorAsState(target.tertiary, animSpec, label = "themeTertiary")
    val onTertiary by animateColorAsState(target.onTertiary, animSpec, label = "themeOnTertiary")
    val background by animateColorAsState(target.background, animSpec, label = "themeBackground")
    val surface by animateColorAsState(target.surface, animSpec, label = "themeSurface")
    val surfaceVariant by animateColorAsState(target.surfaceVariant, animSpec, label = "themeSurfaceVariant")
    val surfaceContainerLowest by animateColorAsState(target.surfaceContainerLowest, animSpec, label = "themeSurfaceLowest")
    val surfaceContainerLow by animateColorAsState(target.surfaceContainerLow, animSpec, label = "themeSurfaceLow")
    val surfaceContainer by animateColorAsState(target.surfaceContainer, animSpec, label = "themeSurfaceContainer")
    val surfaceContainerHigh by animateColorAsState(target.surfaceContainerHigh, animSpec, label = "themeSurfaceHigh")
    val surfaceContainerHighest by animateColorAsState(target.surfaceContainerHighest, animSpec, label = "themeSurfaceHighest")
    val outline by animateColorAsState(target.outline, animSpec, label = "themeOutline")
    val outlineVariant by animateColorAsState(target.outlineVariant, animSpec, label = "themeOutlineVariant")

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
        surface = surface,
        surfaceVariant = surfaceVariant,
        surfaceContainerLowest = surfaceContainerLowest,
        surfaceContainerLow = surfaceContainerLow,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest,
        outline = outline,
        outlineVariant = outlineVariant
    )
}

@Composable
fun TunifyTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    appTheme: TunifyAppTheme = TunifyAppTheme.ROYAL_VIOLET,
    appLanguage: AppLanguage = AppLanguage.ARABIC,
    content: @Composable () -> Unit
) {
    val typography = remember(appLanguage) { buildTunifyTypography(appLanguage) }
    val targetScheme = remember(appTheme) { colorSchemeForTheme(appTheme) }
    val animatedScheme = rememberAnimatedColorScheme(targetScheme)

    CompositionLocalProvider(LocalTunifyAppTheme provides appTheme) {
        MaterialTheme(
            colorScheme = animatedScheme,
            typography = typography,
            content = content
        )
    }
}

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    appTheme: TunifyAppTheme = TunifyAppTheme.ROYAL_VIOLET,
    appLanguage: AppLanguage = AppLanguage.ARABIC,
    content: @Composable () -> Unit
) {
    TunifyTheme(
        darkTheme = darkTheme,
        dynamicColor = dynamicColor,
        appTheme = appTheme,
        appLanguage = appLanguage,
        content = content
    )
}
