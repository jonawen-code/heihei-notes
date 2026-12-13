// Version: V2.0-HeyNote
package dev.dettmer.simplenotes.ui.theme

import android.content.SharedPreferences
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.core.content.edit
import dev.dettmer.simplenotes.BuildConfig
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.toEnumOrDefault

/**
 * FontSizeScale — 四端适配的本机全局字号缩放倍率（仅存本机 SharedPreferences，严禁同步）。
 * 适配不同视距（小米 MIX2S / 小米 13 / 荣耀 Magic9 / 联想小新 Pad Pro）：
 * - 0.9x 紧凑 / 1.0x 标准 / 1.15x 大字 / 1.3x 特大
 */
enum class FontSizeScale(val displayNameResId: Int, val multiplier: Float, val scaleTag: String) {
    COMPACT(R.string.font_size_compact, 0.9f, "0.9x"),
    NORMAL(R.string.font_size_normal, 1.0f, "1.0x"),
    LARGE(R.string.font_size_large, 1.15f, "1.15x"),
    XLARGE(R.string.font_size_xlarge, 1.3f, "1.3x");

    companion object {
        fun fromStored(value: String?): FontSizeScale = when (value) {
            "COMPACT", "SMALL" -> COMPACT
            "NORMAL", "SYSTEM" -> NORMAL
            "LARGE" -> LARGE
            "XLARGE" -> XLARGE
            else -> NORMAL
        }

        fun fromMultiplier(multiplier: Float): FontSizeScale = entries.minByOrNull {
            kotlin.math.abs(it.multiplier - multiplier)
        } ?: NORMAL
    }
}

/** Provides the effective device-local font scale multiplier (default 1.0f). */
val LocalFontSizeMultiplier = staticCompositionLocalOf { 1.0f }

/** UI-Beta: true = neues Design (Editor als Blatt, neue Übersicht). Gesetzt von [SimpleNotesTheme]. */
val LocalNewDesign = staticCompositionLocalOf { false }

/**
 * ThemeMode — controls dark/light behaviour of the app.
 * v2.0.0: Multi-theme system
 *
 * [displayNameResId] is used in the Settings UI chip label.
 * [previewColor] is shown as the surface-color swatch in the chip.
 */
@Suppress("MagicNumber") // Color hex values for preview swatches
enum class ThemeMode(val displayNameResId: Int, val previewColor: Color) {
    SYSTEM(R.string.theme_mode_system, Color(0xFF808080)),
    LIGHT(R.string.theme_mode_light, Color(0xFFFFFBFE)),
    DARK(R.string.theme_mode_dark, Color(0xFF1C1B1F)),
    AMOLED(R.string.theme_mode_amoled, Color.Black)
}

/**
 * ColorTheme — selects the active color palette.
 *
 * [displayNameResId] is used in the Settings UI chip label.
 * [previewColor] is shown as the color swatch in the chip.
 * v2.0.0: Multi-theme system
 */
enum class ColorTheme(val displayNameResId: Int, val previewColor: Color) {
    DEFAULT(R.string.theme_color_default, Color(0xFF6750A4)),
    BLUE(R.string.theme_color_blue, Color(0xFF0062A1)),
    GREEN(R.string.theme_color_green, Color(0xFF276A25)),
    RED(R.string.theme_color_red, Color(0xFFB3261E)),
    PURPLE(R.string.theme_color_purple, Color(0xFF7B1FA2)),
    ORANGE(R.string.theme_color_orange, Color(0xFF8B4500)),
    DYNAMIC(R.string.theme_color_dynamic, Color(0xFF6750A4))
}

/**
 * NotePreviewLength — v2.11.0: presets controlling how many preview lines/items a note card
 * shows in List and Grid view. [gridSmallLines]/[gridLargeLines] map to the SMALL/LARGE tiers
 * of [dev.dettmer.simplenotes.models.NoteSize]. STANDARD matches the previous hardcoded
 * behaviour (List = 3, Grid SMALL = 3 / LARGE = 6) so existing users see no change by default.
 *
 * 🆕 Discussion #110: TITLE_ONLY = 0 Vorschauzeilen — die Karten zeigen nur noch den Titel.
 * Bei titellosen Notizen bleibt die erste Inhaltszeile im Titel-Slot stehen (sonst wäre die
 * Karte leer), siehe NoteCard/NoteCardGrid.
 */
enum class NotePreviewLength(
    val displayNameResId: Int,
    val listLines: Int,
    val gridSmallLines: Int,
    val gridLargeLines: Int,
    val itemMaxLines: Int
) {
    TITLE_ONLY(R.string.note_preview_length_title_only, 0, 0, 0, 1),
    COMPACT(R.string.note_preview_length_compact, 1, 1, 1, 1),
    STANDARD(R.string.note_preview_length_standard, 3, 3, 6, 1),
    LONG(R.string.note_preview_length_long, 5, 4, 8, 2),
    EXTRA_LONG(R.string.note_preview_length_extra_long, 8, 6, 10, 2)
}

/**
 * ThemePreferences — reads and writes theme settings to SharedPreferences.
 * Matches the same [Constants.PREFS_NAME] prefs file used by all other settings.
 * v2.0.0: Multi-theme system
 */
object ThemePreferences {
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_COLOR_THEME = "color_theme"
    internal const val KEY_FONT_SIZE_SCALE = "font_size_scale"
    internal const val KEY_FONT_SCALE_MULTIPLIER = "font_scale_multiplier"
    private const val KEY_NOTE_PREVIEW_LENGTH = "note_preview_length"

    fun getThemeMode(prefs: SharedPreferences): ThemeMode {
        val stored = prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.name)
        return stored.toEnumOrDefault(ThemeMode.SYSTEM)
    }

    fun setThemeMode(prefs: SharedPreferences, mode: ThemeMode) {
        prefs.edit { putString(KEY_THEME_MODE, mode.name) }
    }

    fun getColorTheme(prefs: SharedPreferences): ColorTheme {
        val stored = prefs.getString(KEY_COLOR_THEME, ColorTheme.DYNAMIC.name)
        return stored.toEnumOrDefault(ColorTheme.DYNAMIC)
    }

    fun setColorTheme(prefs: SharedPreferences, theme: ColorTheme) {
        prefs.edit { putString(KEY_COLOR_THEME, theme.name) }
    }

    fun getFontSizeScale(prefs: SharedPreferences): FontSizeScale {
        if (prefs.contains(KEY_FONT_SCALE_MULTIPLIER)) {
            return FontSizeScale.fromMultiplier(prefs.getFloat(KEY_FONT_SCALE_MULTIPLIER, FontSizeScale.NORMAL.multiplier))
        }
        return FontSizeScale.fromStored(prefs.getString(KEY_FONT_SIZE_SCALE, FontSizeScale.NORMAL.name))
    }

    fun setFontSizeScale(prefs: SharedPreferences, scale: FontSizeScale) {
        // 严格仅保存在设备本地 SharedPreferences，严禁写入同步数据
        prefs.edit {
            putString(KEY_FONT_SIZE_SCALE, scale.name)
            putFloat(KEY_FONT_SCALE_MULTIPLIER, scale.multiplier)
        }
    }

    /** 读取本机持久化的全局字号缩放倍率（0.9f / 1.0f / 1.15f / 1.3f）。 */
    fun getFontScaleMultiplier(prefs: SharedPreferences): Float = getFontSizeScale(prefs).multiplier

    fun setFontScaleMultiplier(prefs: SharedPreferences, multiplier: Float) {
        setFontSizeScale(prefs, FontSizeScale.fromMultiplier(multiplier))
    }

    /** UI-Beta: neues Design. Ab Werk an in Debug- und Beta-Builds, aus im stabilen Release. */
    fun isNewDesign(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(Constants.KEY_NEW_DESIGN, BuildConfig.BETA_BUILD || BuildConfig.DEBUG)

    fun setNewDesign(prefs: SharedPreferences, enabled: Boolean) {
        prefs.edit { putBoolean(Constants.KEY_NEW_DESIGN, enabled) }
    }

    fun getNotePreviewLength(prefs: SharedPreferences): NotePreviewLength {
        val stored = prefs.getString(KEY_NOTE_PREVIEW_LENGTH, NotePreviewLength.STANDARD.name)
        return stored.toEnumOrDefault(NotePreviewLength.STANDARD)
    }

    fun setNotePreviewLength(prefs: SharedPreferences, length: NotePreviewLength) {
        prefs.edit { putString(KEY_NOTE_PREVIEW_LENGTH, length.name) }
    }
}
// Version: V2.0-HeyNote
