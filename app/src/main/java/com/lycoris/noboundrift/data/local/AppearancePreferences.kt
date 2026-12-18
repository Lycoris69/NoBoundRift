package com.lycoris.noboundrift.data.local

import android.content.SharedPreferences
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

enum class AppTheme(val displayName: String) {
    DARK("Dark"),
    AMOLED("AMOLED"),
    LIGHT("Light"),
    SYSTEM("System"),
}

/** Named accent presets — actual Color values are resolved in the theme layer. */
enum class AccentColor(val displayName: String) {
    VIOLET("Violet"),
    BLUE("Blue"),
    TEAL("Teal"),
    GREEN("Green"),
    ROSE("Rose"),
    ORANGE("Orange"),
}

enum class AppFont(val displayName: String) {
    DEFAULT("Default"),
    SERIF("Serif"),
}

enum class AppPreset(val displayName: String) {
    NONE("None"),
    MIDNIGHT("Midnight"),
    FOREST("Forest"),
    SAKURA("Sakura"),
    OCEAN("Ocean"),
    SUNSET("Sunset"),
    NOIR("Noir"),
}

@Singleton
class AppearancePreferences @Inject constructor(private val prefs: SharedPreferences) {

    companion object {
        const val KEY_APP_THEME = "app_theme"
        const val KEY_ACCENT_COLOR = "accent_color"
        const val KEY_APP_FONT = "app_font"
        const val KEY_APP_PRESET = "app_preset"
        const val KEY_HIDE_BAR_LABELS = "hide_bottom_bar_labels"
        val DEFAULT_THEME = AppTheme.DARK
        val DEFAULT_ACCENT = AccentColor.VIOLET
        val DEFAULT_FONT = AppFont.DEFAULT
        val DEFAULT_PRESET = AppPreset.NONE
        const val DEFAULT_HIDE_LABELS = false
    }

    // ── Theme ─────────────────────────────────────────────────────────────────

    fun getAppTheme(): AppTheme = prefs.getEnum(KEY_APP_THEME, DEFAULT_THEME)

    fun setAppTheme(theme: AppTheme) {
        prefs.edit().putString(KEY_APP_THEME, theme.name).apply()
    }

    fun observeAppTheme(): Flow<AppTheme> = prefs.observe(KEY_APP_THEME) { getAppTheme() }

    // ── Accent colour ─────────────────────────────────────────────────────────

    fun getAccentColor(): AccentColor = prefs.getEnum(KEY_ACCENT_COLOR, DEFAULT_ACCENT)

    fun setAccentColor(color: AccentColor) {
        prefs.edit().putString(KEY_ACCENT_COLOR, color.name).apply()
    }

    fun observeAccentColor(): Flow<AccentColor> = prefs.observe(KEY_ACCENT_COLOR) { getAccentColor() }

    // ── Font ──────────────────────────────────────────────────────────────────

    fun getAppFont(): AppFont = prefs.getEnum(KEY_APP_FONT, DEFAULT_FONT)

    fun setAppFont(font: AppFont) {
        prefs.edit().putString(KEY_APP_FONT, font.name).apply()
    }

    fun observeAppFont(): Flow<AppFont> = prefs.observe(KEY_APP_FONT) { getAppFont() }

    // ── Preset theme ──────────────────────────────────────────────────────────

    fun getAppPreset(): AppPreset = prefs.getEnum(KEY_APP_PRESET, DEFAULT_PRESET)

    fun setAppPreset(preset: AppPreset) {
        prefs.edit().putString(KEY_APP_PRESET, preset.name).apply()
    }

    fun observeAppPreset(): Flow<AppPreset> = prefs.observe(KEY_APP_PRESET) { getAppPreset() }

    // ── Hide bottom bar labels ─────────────────────────────────────────────────

    fun getHideBottomBarLabels(): Boolean = prefs.getBoolean(KEY_HIDE_BAR_LABELS, DEFAULT_HIDE_LABELS)

    fun setHideBottomBarLabels(hide: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE_BAR_LABELS, hide).apply()
    }

    fun observeHideBottomBarLabels(): Flow<Boolean> = prefs.observe(KEY_HIDE_BAR_LABELS) { getHideBottomBarLabels() }
}
