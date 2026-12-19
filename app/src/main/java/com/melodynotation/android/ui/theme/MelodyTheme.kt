package com.melodynotation.android.ui.theme

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

enum class MelodyThemeId(
    val key: String,
    val labelZh: String,
    val labelEn: String,
    val isDark: Boolean,
) {
    LIGHT("light", "浅色 · Light", "Light", false),
    DARK("dark", "深色 · Dark", "Dark", true),
    BEIGE("beige", "米色 · Beige", "Beige", false),
    OLIVE("olive", "橄榄绿 · Olive", "Olive", false);

    companion object {
        fun fromKey(key: String?): MelodyThemeId =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: LIGHT
    }
}

@Immutable
data class MelodyPalette(
    val id: MelodyThemeId,
    val window: Color,
    val surface: Color,
    val soft: Color,
    val paper: Color,
    val ink: Color,
    val secondary: Color,
    val line: Color,
    val accent: Color,
    val onAccent: Color,
    val selected: Color,
    val error: Color,
    val track: Color,
    val glass: Color,
    val glassEdge: Color,
    // Score-paper tokens matching desktop src/png.py SCORE_THEMES
    val scoreTitle: Color,
    val scoreInk: Color,
    val scoreMeta: Color,
    val scoreMuted: Color,
    val scoreSelectedFill: Color,
    val scoreSelectedLine: Color,
    val scoreInvalidFill: Color,
    val scoreInvalidInk: Color,
    // Piano keyboard tokens matching desktop src/qt_piano.py PianoKeys._color
    val pianoWhiteKey: Color,
    val pianoWhiteKeyActive: Color,
    val pianoBlackKey: Color,
    val pianoBlackKeyActive: Color,
    val pianoKeyLabel: Color,
    val pianoBlackKeyLabel: Color,
    val pianoKeyBorder: Color,
    // Drum / DAW track accents
    val drumKickColor: Color,
    val drumSnareColor: Color,
    val drumHihatColor: Color,
)

private val LightPalette = MelodyPalette(
    id = MelodyThemeId.LIGHT,
    window = Color(0xFFF4F7FA),
    surface = Color(0xFFFFFFFF),
    soft = Color(0xFFF0F4F8),
    paper = Color(0xFFFFFFFF),
    ink = Color(0xFF1A2939),
    secondary = Color(0xFF64758A),
    line = Color(0xFFDDE5ED),
    accent = Color(0xFF3275A9),
    onAccent = Color(0xFFFFFFFF),
    selected = Color(0xFFDDEFFC),
    error = Color(0xFFB84B48),
    track = Color(0xFFDDEBFA),
    glass = Color(0xD6FFFFFF),
    glassEdge = Color(0xFFDFE6ED),
    scoreTitle = Color(0xFF171F2C),
    scoreInk = Color(0xFF152238),
    scoreMeta = Color(0xFF475569),
    scoreMuted = Color(0xFF64748B),
    scoreSelectedFill = Color(0xFFD7F3FF),
    scoreSelectedLine = Color(0xFF1486C8),
    scoreInvalidFill = Color(0xFFFFF2F0),
    scoreInvalidInk = Color(0xFFB42318),
    pianoWhiteKey = Color(0xFFFFFFFF),
    pianoWhiteKeyActive = Color(0xFFA8D9EF),
    pianoBlackKey = Color(0xFF1D1F24),
    pianoBlackKeyActive = Color(0xFF3275A9),
    pianoKeyLabel = Color(0xFF536171),
    pianoBlackKeyLabel = Color(0xFFFFFFFF),
    pianoKeyBorder = Color(0xFFDDE5ED),
    drumKickColor = Color(0xFF3275A9),
    drumSnareColor = Color(0xFFC77832),
    drumHihatColor = Color(0xFF3C8A6D),
)

private val DarkPalette = MelodyPalette(
    id = MelodyThemeId.DARK,
    window = Color(0xFF151C26),
    surface = Color(0xFF222D3A),
    soft = Color(0xFF2B3847),
    paper = Color(0xFF293544),
    ink = Color(0xFFE9F2FC),
    secondary = Color(0xFFA8B8C9),
    line = Color(0xFF384758),
    accent = Color(0xFF8CB8E9),
    onAccent = Color(0xFF172331),
    selected = Color(0xFF344F69),
    error = Color(0xFFF0A5AA),
    track = Color(0xFF3B5875),
    glass = Color(0xDA222D3A),
    glassEdge = Color(0xFF455568),
    scoreTitle = Color(0xFFF2F6FA),
    scoreInk = Color(0xFFEBF2FA),
    scoreMeta = Color(0xFFBBCBDD),
    scoreMuted = Color(0xFFAABACC),
    scoreSelectedFill = Color(0xFF36536B),
    scoreSelectedLine = Color(0xFF8BCBFF),
    scoreInvalidFill = Color(0xFF563842),
    scoreInvalidInk = Color(0xFFFFB1B6),
    pianoWhiteKey = Color(0xFFD5DFEA),
    pianoWhiteKeyActive = Color(0xFF8DAFC6),
    pianoBlackKey = Color(0xFF182131),
    pianoBlackKeyActive = Color(0xFF8CB8E9),
    pianoKeyLabel = Color(0xFF536171),
    pianoBlackKeyLabel = Color(0xFFFFFFFF),
    pianoKeyBorder = Color(0xFF384758),
    drumKickColor = Color(0xFF8CB8E9),
    drumSnareColor = Color(0xFFE6AC6B),
    drumHihatColor = Color(0xFF77C9A8),
)

private val BeigePalette = MelodyPalette(
    id = MelodyThemeId.BEIGE,
    window = Color(0xFFF4F0E7),
    surface = Color(0xFFFFFDF8),
    soft = Color(0xFFECE6D9),
    paper = Color(0xFFFAF6EB),
    ink = Color(0xFF302D27),
    secondary = Color(0xFF756C5E),
    line = Color(0xFFD9CFBD),
    accent = Color(0xFF84603E),
    onAccent = Color(0xFFFFFFFF),
    selected = Color(0xFFEADCC6),
    error = Color(0xFFA43D3A),
    track = Color(0xFFE6D6BD),
    glass = Color(0xDAFFFDF8),
    glassEdge = Color(0xFFDED5C8),
    scoreTitle = Color(0xFF352E26),
    scoreInk = Color(0xFF342C24),
    scoreMeta = Color(0xFF77644F),
    scoreMuted = Color(0xFF887764),
    scoreSelectedFill = Color(0xFFEADCC6),
    scoreSelectedLine = Color(0xFF9C7652),
    scoreInvalidFill = Color(0xFFF7DEDA),
    scoreInvalidInk = Color(0xFFA43D3A),
    pianoWhiteKey = Color(0xFFFFF7E8),
    pianoWhiteKeyActive = Color(0xFFE8C797),
    pianoBlackKey = Color(0xFF554535),
    pianoBlackKeyActive = Color(0xFF84603E),
    pianoKeyLabel = Color(0xFF756C5E),
    pianoBlackKeyLabel = Color(0xFFFFFFFF),
    pianoKeyBorder = Color(0xFFD9CFBD),
    drumKickColor = Color(0xFF84603E),
    drumSnareColor = Color(0xFFB5693A),
    drumHihatColor = Color(0xFF5E7E5D),
)

private val OlivePalette = MelodyPalette(
    id = MelodyThemeId.OLIVE,
    window = Color(0xFFEDEFE5),
    surface = Color(0xFFF8F9F3),
    soft = Color(0xFFE3E8D9),
    paper = Color(0xFFF1F3E8),
    ink = Color(0xFF2E372C),
    secondary = Color(0xFF687661),
    line = Color(0xFFCED6C3),
    accent = Color(0xFF64794B),
    onAccent = Color(0xFFFFFFFF),
    selected = Color(0xFFDDE7CB),
    error = Color(0xFFA34842),
    track = Color(0xFFD3E0C4),
    glass = Color(0xD8F8F9F3),
    glassEdge = Color(0xFFCDD7C2),
    scoreTitle = Color(0xFF30382B),
    scoreInk = Color(0xFF293529),
    scoreMeta = Color(0xFF61715A),
    scoreMuted = Color(0xFF74826C),
    scoreSelectedFill = Color(0xFFDDE7CB),
    scoreSelectedLine = Color(0xFF64794B),
    scoreInvalidFill = Color(0xFFF3DFDA),
    scoreInvalidInk = Color(0xFFA34842),
    pianoWhiteKey = Color(0xFFE7F1DC),
    pianoWhiteKeyActive = Color(0xFFB8D5A9),
    pianoBlackKey = Color(0xFF43583C),
    pianoBlackKeyActive = Color(0xFF64794B),
    pianoKeyLabel = Color(0xFF687661),
    pianoBlackKeyLabel = Color(0xFFFFFFFF),
    pianoKeyBorder = Color(0xFFCED6C3),
    drumKickColor = Color(0xFF64794B),
    drumSnareColor = Color(0xFFA67844),
    drumHihatColor = Color(0xFF4C7A68),
)

fun paletteFor(themeId: MelodyThemeId): MelodyPalette = when (themeId) {
    MelodyThemeId.LIGHT -> LightPalette
    MelodyThemeId.DARK -> DarkPalette
    MelodyThemeId.BEIGE -> BeigePalette
    MelodyThemeId.OLIVE -> OlivePalette
}

private fun MelodyPalette.toMaterialColorScheme(): ColorScheme = if (id.isDark) {
    darkColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = selected,
        onPrimaryContainer = ink,
        secondary = secondary,
        onSecondary = onAccent,
        secondaryContainer = soft,
        onSecondaryContainer = ink,
        tertiary = track,
        onTertiary = ink,
        background = window,
        onBackground = ink,
        surface = surface,
        onSurface = ink,
        surfaceVariant = soft,
        onSurfaceVariant = secondary,
        surfaceContainerLowest = window,
        surfaceContainerLow = window,
        surfaceContainer = surface,
        surfaceContainerHigh = soft,
        surfaceContainerHighest = selected,
        outline = line,
        outlineVariant = glassEdge,
        error = error,
        onError = onAccent,
        errorContainer = scoreInvalidFill,
        onErrorContainer = scoreInvalidInk,
    )
} else {
    lightColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = selected,
        onPrimaryContainer = ink,
        secondary = secondary,
        onSecondary = onAccent,
        secondaryContainer = soft,
        onSecondaryContainer = ink,
        tertiary = track,
        onTertiary = ink,
        background = window,
        onBackground = ink,
        surface = surface,
        onSurface = ink,
        surfaceVariant = soft,
        onSurfaceVariant = secondary,
        surfaceContainerLowest = surface,
        surfaceContainerLow = window,
        surfaceContainer = surface,
        surfaceContainerHigh = soft,
        surfaceContainerHighest = selected,
        outline = line,
        outlineVariant = glassEdge,
        error = error,
        onError = onAccent,
        errorContainer = scoreInvalidFill,
        onErrorContainer = scoreInvalidInk,
    )
}

private val MelodyTypography = Typography(
    titleLarge = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp),
    titleSmall = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, lineHeight = 18.sp),
    bodyLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal, lineHeight = 20.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, lineHeight = 18.sp),
    bodySmall = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, lineHeight = 16.sp),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, lineHeight = 14.sp),
)

enum class UiLanguage(
    val key: String,
    val label: String,
) {
    ZH("zh", "中文"),
    EN("en", "English");

    companion object {
        fun fromKey(key: String?): UiLanguage =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: ZH
    }
}

@Immutable
data class VisionConfig(
    val apiKey: String = "",
    val baseUrl: String = MelodyThemeDefaults.DEFAULT_VISION_BASE_URL,
    val model: String = MelodyThemeDefaults.DEFAULT_VISION_MODEL,
) {
    val isConfigured: Boolean
        get() = apiKey.isNotBlank() && baseUrl.isNotBlank() && model.isNotBlank()
}

val LocalMelodyPalette = staticCompositionLocalOf { LightPalette }
val LocalUiLanguage = staticCompositionLocalOf { UiLanguage.ZH }

object UiStrings {
    fun pick(language: UiLanguage, zh: String, en: String): String =
        if (language == UiLanguage.EN) en else zh
}

@Composable
fun uiText(zh: String, en: String): String =
    UiStrings.pick(LocalUiLanguage.current, zh, en)

object MelodyThemeDefaults {
    const val PREFS_NAME = "melody_notation_prefs"
    const val KEY_THEME = "theme_id"
    const val KEY_LANGUAGE = "ui_language"
    const val KEY_BARS_PER_ROW = "default_bars_per_row"
    const val KEY_LAST_PROJECT = "last_project_root"
    const val KEY_VISION_API_KEY = "vision_api_key"
    const val KEY_VISION_BASE_URL = "vision_base_url"
    const val KEY_VISION_MODEL = "vision_model"

    const val DEFAULT_VISION_BASE_URL = "https://api.deepseek.com"
    const val DEFAULT_VISION_MODEL = "deepseek-flash"

    fun loadTheme(context: Context): MelodyThemeId {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return MelodyThemeId.fromKey(prefs.getString(KEY_THEME, MelodyThemeId.LIGHT.key))
    }

    fun saveTheme(context: Context, themeId: MelodyThemeId) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, themeId.key)
            .apply()
    }

    fun loadLanguage(context: Context): UiLanguage {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return UiLanguage.fromKey(prefs.getString(KEY_LANGUAGE, UiLanguage.ZH.key))
    }

    fun saveLanguage(context: Context, language: UiLanguage) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, language.key)
            .apply()
    }

    fun loadBarsPerRow(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_BARS_PER_ROW, 0).coerceIn(0, 8)
    }

    fun saveBarsPerRow(context: Context, barsPerRow: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_BARS_PER_ROW, barsPerRow.coerceIn(0, 8))
            .apply()
    }

    fun loadLastProject(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_LAST_PROJECT, null)
    }

    fun saveLastProject(context: Context, projectRoot: String?) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_PROJECT, projectRoot)
            .apply()
    }

    fun loadVisionConfig(context: Context): VisionConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return VisionConfig(
            apiKey = prefs.getString(KEY_VISION_API_KEY, "") ?: "",
            baseUrl = prefs.getString(KEY_VISION_BASE_URL, DEFAULT_VISION_BASE_URL)
                ?.takeIf { it.isNotBlank() } ?: DEFAULT_VISION_BASE_URL,
            model = prefs.getString(KEY_VISION_MODEL, DEFAULT_VISION_MODEL)
                ?.takeIf { it.isNotBlank() } ?: DEFAULT_VISION_MODEL,
        )
    }

    fun saveVisionConfig(context: Context, config: VisionConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_VISION_API_KEY, config.apiKey.trim())
            .putString(KEY_VISION_BASE_URL, config.baseUrl.trim().ifBlank { DEFAULT_VISION_BASE_URL })
            .putString(KEY_VISION_MODEL, config.model.trim().ifBlank { DEFAULT_VISION_MODEL })
            .apply()
    }
}

@Composable
fun MelodyTheme(
    themeId: MelodyThemeId = MelodyThemeId.LIGHT,
    language: UiLanguage = UiLanguage.ZH,
    content: @Composable () -> Unit,
) {
    val palette = paletteFor(themeId)
    CompositionLocalProvider(
        LocalMelodyPalette provides palette,
        LocalUiLanguage provides language,
    ) {
        MaterialTheme(
            colorScheme = palette.toMaterialColorScheme(),
            typography = MelodyTypography,
            content = content,
        )
    }
}
