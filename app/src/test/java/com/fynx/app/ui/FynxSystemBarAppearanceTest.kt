package com.fynx.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FynxSystemBarAppearanceTest {
    @Test
    fun appLightAppearanceOverridesDarkAndroidSystemTheme() {
        assertEquals(false, fynxEffectiveDarkMode("Light", systemDarkMode = true, scheduledNightModeActive = false))
        assertEquals(FynxSystemBarIconAppearance(true, true), fynxSystemBarIconAppearance(
            darkMode = fynxEffectiveDarkMode("Light", systemDarkMode = true, scheduledNightModeActive = false)
        ))
    }

    @Test
    fun appDarkAppearanceOverridesLightAndroidSystemTheme() {
        assertEquals(true, fynxEffectiveDarkMode("Dark", systemDarkMode = false, scheduledNightModeActive = false))
        assertEquals(FynxSystemBarIconAppearance(false, false), fynxSystemBarIconAppearance(
            darkMode = fynxEffectiveDarkMode("Dark", systemDarkMode = false, scheduledNightModeActive = false)
        ))
    }

    @Test
    fun systemAppearanceFollowsAndroidSystemTheme() {
        assertEquals(true, fynxEffectiveDarkMode("System", systemDarkMode = true, scheduledNightModeActive = false))
        assertEquals(false, fynxEffectiveDarkMode("System", systemDarkMode = false, scheduledNightModeActive = false))
    }

    @Test
    fun scheduledNightModeCanDarkenSystemAppearance() {
        assertEquals(true, fynxEffectiveDarkMode("System", systemDarkMode = false, scheduledNightModeActive = true))
    }

    @Test
    fun brandedDarkAppearancesAlwaysUseLightSystemBarIcons() {
        listOf("Charcoal Black", "Black AMOLED").forEach { appearance ->
            assertEquals(true, fynxEffectiveDarkMode(appearance, systemDarkMode = false, scheduledNightModeActive = false))
            assertEquals(FynxSystemBarIconAppearance(false, false), fynxSystemBarIconAppearance(
                darkMode = fynxEffectiveDarkMode(appearance, systemDarkMode = false, scheduledNightModeActive = false)
            ))
        }
    }

    @Test
    fun lightAppearanceUsesDarkSystemBarIcons() {
        assertEquals(FynxSystemBarIconAppearance(true, true), fynxSystemBarIconAppearance(darkMode = false))
    }

    @Test
    fun darkAppearanceUsesLightSystemBarIcons() {
        assertEquals(FynxSystemBarIconAppearance(false, false), fynxSystemBarIconAppearance(darkMode = true))
    }

    @Test
    fun lightThemeSecondaryTextMeetsWcagAaContrastOnPageBackground() {
        assertTrue(
            "Light-theme secondary text must meet 4.5:1 contrast on the page background",
            contrastRatio(FynxDesign.LightTextSecondary, FynxDesign.LightBackground) >= 4.5f
        )
    }

    private fun contrastRatio(foreground: Color, background: Color): Float {
        val foregroundLuminance = foreground.luminance()
        val backgroundLuminance = background.luminance()
        val lighter = maxOf(foregroundLuminance, backgroundLuminance)
        val darker = minOf(foregroundLuminance, backgroundLuminance)
        return (lighter + 0.05f) / (darker + 0.05f)
    }
}
