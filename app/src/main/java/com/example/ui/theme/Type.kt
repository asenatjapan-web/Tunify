@file:OptIn(ExperimentalTextApi::class)

package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.util.AppLanguage

/**
 * Bundled Google Fonts installed locally in res/font/:
 * - Arabic Primary Display & UI: Alexandria (modern geometric Arabic, bold & ultra-clean)
 * - Arabic Secondary Fallback: IBM Plex Sans Arabic (crisp, legible body support)
 * - English / Numbers: Plus Jakarta Sans (Spotify-grade geometric humanist clarity)
 */
val AlexandriaFontFamily = FontFamily(
    Font(
        resId = R.font.alexandria,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400))
    ),
    Font(
        resId = R.font.alexandria,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500))
    ),
    Font(
        resId = R.font.alexandria,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600))
    ),
    Font(
        resId = R.font.alexandria,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700))
    ),
    Font(
        resId = R.font.alexandria,
        weight = FontWeight.ExtraBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(800))
    )
)

val IbmPlexArabicFontFamily = FontFamily(
    Font(
        resId = R.font.ibm_plex_sans_arabic,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400))
    ),
    Font(
        resId = R.font.ibm_plex_sans_arabic,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500))
    ),
    Font(
        resId = R.font.ibm_plex_sans_arabic,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600))
    ),
    Font(
        resId = R.font.ibm_plex_sans_arabic,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700))
    )
)

val PlusJakartaSansFontFamily = FontFamily(
    Font(
        resId = R.font.plus_jakarta_sans,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400))
    ),
    Font(
        resId = R.font.plus_jakarta_sans,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500))
    ),
    Font(
        resId = R.font.plus_jakarta_sans,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600))
    ),
    Font(
        resId = R.font.plus_jakarta_sans,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700))
    ),
    Font(
        resId = R.font.plus_jakarta_sans,
        weight = FontWeight.ExtraBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(800))
    )
)

/**
 * Enforces tabular lining figures (`tnum`) so timers, durations, percentages, and Wrapped
 * counters align cleanly without horizontal layout jitter as digits tick.
 */
fun TextStyle.tabularNums(): TextStyle = copy(fontFeatureSettings = "tnum")

@Suppress("DEPRECATION")
private val arabicPlatformStyle = PlatformTextStyle(includeFontPadding = true)

fun buildTunifyTypography(language: AppLanguage): Typography {
    val isArabic = language == AppLanguage.ARABIC
    val family = if (isArabic) AlexandriaFontFamily else PlusJakartaSansFontFamily
    val platformStyle = if (isArabic) arabicPlatformStyle else null

    return Typography(
        displayLarge = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 48.sp,
            lineHeight = if (isArabic) 62.sp else 54.sp,
            letterSpacing = if (isArabic) 0.sp else (-0.5).sp,
            platformStyle = platformStyle
        ),
        displayMedium = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 40.sp,
            lineHeight = if (isArabic) 52.sp else 46.sp,
            letterSpacing = if (isArabic) 0.sp else (-0.4).sp,
            platformStyle = platformStyle
        ),
        displaySmall = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Bold,
            fontSize = 32.sp,
            lineHeight = if (isArabic) 42.sp else 38.sp,
            letterSpacing = if (isArabic) 0.sp else (-0.3).sp,
            platformStyle = platformStyle
        ),
        headlineLarge = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 28.sp,
            lineHeight = if (isArabic) 36.sp else 34.sp,
            letterSpacing = if (isArabic) 0.sp else (-0.3).sp,
            platformStyle = platformStyle
        ),
        headlineMedium = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Bold,
            fontSize = 24.sp,
            lineHeight = if (isArabic) 32.sp else 30.sp,
            letterSpacing = if (isArabic) 0.sp else (-0.25).sp,
            platformStyle = platformStyle
        ),
        headlineSmall = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Bold,
            fontSize = 21.sp,
            lineHeight = if (isArabic) 28.sp else 27.sp,
            letterSpacing = if (isArabic) 0.sp else (-0.2).sp,
            platformStyle = platformStyle
        ),
        titleLarge = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
            lineHeight = if (isArabic) 26.sp else 26.sp,
            letterSpacing = if (isArabic) 0.sp else (-0.15).sp,
            platformStyle = platformStyle
        ),
        titleMedium = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            lineHeight = if (isArabic) 22.sp else 22.sp,
            letterSpacing = 0.sp,
            platformStyle = platformStyle
        ),
        titleSmall = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            lineHeight = if (isArabic) 20.sp else 20.sp,
            letterSpacing = 0.sp,
            platformStyle = platformStyle
        ),
        bodyLarge = TextStyle(
            fontFamily = family,
            fontWeight = if (isArabic) FontWeight.Medium else FontWeight.Normal,
            fontSize = 16.sp,
            lineHeight = if (isArabic) 24.sp else 23.sp,
            letterSpacing = 0.sp,
            platformStyle = platformStyle
        ),
        bodyMedium = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Medium,
            fontSize = 14.5.sp,
            lineHeight = if (isArabic) 22.sp else 20.sp,
            letterSpacing = 0.sp,
            platformStyle = platformStyle
        ),
        bodySmall = TextStyle(
            fontFamily = family,
            fontWeight = if (isArabic) FontWeight.Medium else FontWeight.Normal,
            fontSize = 12.5.sp,
            lineHeight = if (isArabic) 19.sp else 17.5.sp,
            letterSpacing = 0.sp,
            platformStyle = platformStyle
        ),
        labelLarge = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.5.sp,
            lineHeight = if (isArabic) 19.sp else 18.sp,
            letterSpacing = 0.sp,
            platformStyle = platformStyle
        ),
        labelMedium = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = if (isArabic) 18.sp else 16.sp,
            letterSpacing = if (isArabic) 0.sp else 0.1.sp,
            platformStyle = platformStyle
        ),
        labelSmall = TextStyle(
            fontFamily = family,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
            lineHeight = if (isArabic) 16.5.sp else 15.sp,
            letterSpacing = if (isArabic) 0.sp else 0.15.sp,
            platformStyle = platformStyle
        )
    )
}

val Typography: Typography = buildTunifyTypography(AppLanguage.ARABIC)
