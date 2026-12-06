package com.example

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AlexandriaFontFamily
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.MidnightBackground
import com.example.ui.theme.MidnightSurfaceContainer
import com.example.ui.theme.ObsidianPrimary
import com.example.ui.theme.PlusJakartaSansFontFamily
import com.example.ui.theme.TunifyAppTheme
import com.example.ui.theme.TunifyDarkBackground
import com.example.ui.theme.TunifyDarkSurfaceContainer
import com.example.ui.theme.VioletPrimary
import com.example.ui.theme.buildTunifyTypography
import com.example.ui.theme.colorSchemeForTheme
import com.example.util.AppLanguage
import com.example.util.ColorExtractor
import com.example.util.TunifyUpgradeCopy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ThemeAndBackdropTest {

    @Test
    fun themeStorageKeyRoundTripsAndDefaultsToRoyalViolet() {
        assertEquals(TunifyAppTheme.SPOTIFY_OBSIDIAN, TunifyAppTheme.fromStorageKey("spotify_obsidian"))
        assertEquals(TunifyAppTheme.ROYAL_VIOLET, TunifyAppTheme.fromStorageKey("royal_violet"))
        assertEquals(TunifyAppTheme.MIDNIGHT_CYAN, TunifyAppTheme.fromStorageKey("midnight_cyan"))
        assertEquals(TunifyAppTheme.ROYAL_VIOLET, TunifyAppTheme.fromStorageKey(null))
        assertEquals(TunifyAppTheme.ROYAL_VIOLET, TunifyAppTheme.fromStorageKey("unknown_theme"))
    }

    @Test
    fun colorSchemesExposeDistinctPalettesAndReadableContrast() {
        val obsidian = colorSchemeForTheme(TunifyAppTheme.SPOTIFY_OBSIDIAN)
        assertEquals(ObsidianPrimary, obsidian.primary)
        assertEquals(Color.Black, obsidian.onPrimary)
        assertEquals(TunifyDarkBackground, obsidian.background)
        assertEquals(TunifyDarkSurfaceContainer, obsidian.surfaceContainer)

        val violet = colorSchemeForTheme(TunifyAppTheme.ROYAL_VIOLET)
        assertEquals(VioletPrimary, violet.primary)
        assertEquals(Color.White, violet.onPrimary)
        assertEquals(TunifyDarkBackground, violet.background)

        val cyan = colorSchemeForTheme(TunifyAppTheme.MIDNIGHT_CYAN)
        assertEquals(CyanPrimary, cyan.primary)
        assertEquals(Color.Black, cyan.onPrimary)
        assertEquals(MidnightBackground, cyan.background)
        assertEquals(MidnightSurfaceContainer, cyan.surfaceContainer)

        assertNotEquals(obsidian.primary, violet.primary)
        assertNotEquals(obsidian.primary, cyan.primary)
        assertNotEquals(obsidian.background, cyan.background)
    }

    @Test
    fun bilingualThemeCopyIsPopulatedForArabicAndEnglish() {
        listOf(TunifyUpgradeCopy.Arabic, TunifyUpgradeCopy.English).forEach { copy ->
            assertTrue(copy.themeSectionTitle.isNotBlank())
            assertTrue(copy.themeCardTitle.isNotBlank())
            assertTrue(copy.themeObsidianTitle.isNotBlank())
            assertTrue(copy.themeVioletTitle.isNotBlank())
            assertTrue(copy.themeCyanTitle.isNotBlank())
            assertTrue(copy.spotifyImportEntryTitle.isNotBlank())
            assertTrue(copy.spotifySearchCtaPill.isNotBlank())
        }
    }

    @Test
    fun arabicTypographyUsesAlexandriaWithZeroLetterSpacingAndMinimumMediumWeight() {
        val arabicType = buildTunifyTypography(AppLanguage.ARABIC)
        val allArabicStyles = listOf(
            arabicType.displayLarge,
            arabicType.displayMedium,
            arabicType.displaySmall,
            arabicType.headlineLarge,
            arabicType.headlineMedium,
            arabicType.headlineSmall,
            arabicType.titleLarge,
            arabicType.titleMedium,
            arabicType.titleSmall,
            arabicType.bodyLarge,
            arabicType.bodyMedium,
            arabicType.bodySmall,
            arabicType.labelLarge,
            arabicType.labelMedium,
            arabicType.labelSmall
        )
        allArabicStyles.forEach { style ->
            assertEquals(AlexandriaFontFamily, style.fontFamily)
            assertEquals(0.sp, style.letterSpacing)
            assertTrue((style.fontWeight?.weight ?: 0) >= FontWeight.Medium.weight)
            assertTrue(style.lineHeight > style.fontSize)
        }

        val englishType = buildTunifyTypography(AppLanguage.ENGLISH)
        assertEquals(PlusJakartaSansFontFamily, englishType.bodyLarge.fontFamily)
        assertEquals(PlusJakartaSansFontFamily, englishType.headlineMedium.fontFamily)
    }

    @Test
    fun colorExtractorFallsBackGracefullyWhenCoverIsMissing() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val expected = ColorExtractor.deterministicPalette("Amr Diab - Tamally Maak")
        val extracted = ColorExtractor.extractPalette(
            context = context,
            coverUri = null,
            fallbackSeed = "Amr Diab - Tamally Maak"
        )
        assertEquals(expected, extracted)
        assertNotEquals(Color.Transparent, extracted.primaryGlow)
        assertNotEquals(Color.Transparent, extracted.secondaryGlow)
    }
}
