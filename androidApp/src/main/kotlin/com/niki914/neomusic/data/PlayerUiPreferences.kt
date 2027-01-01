package com.niki914.neomusic.data

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.core.content.edit
import com.nevoit.material.theme.PaletteAccent
import com.nevoit.material.theme.tokens.Amber500
import com.nevoit.material.theme.tokens.Blue500
import com.nevoit.material.theme.tokens.Cyan500
import com.nevoit.material.theme.tokens.Emerald500
import com.nevoit.material.theme.tokens.Fuchsia500
import com.nevoit.material.theme.tokens.Green500
import com.nevoit.material.theme.tokens.Indigo500
import com.nevoit.material.theme.tokens.Lime500
import com.nevoit.material.theme.tokens.Orange500
import com.nevoit.material.theme.tokens.Pink500
import com.nevoit.material.theme.tokens.Purple500
import com.nevoit.material.theme.tokens.Sky500
import com.nevoit.material.theme.tokens.Teal500
import com.nevoit.material.theme.tokens.Violet500
import com.nevoit.material.theme.tokens.Yellow500
import com.niki914.neomusic.lyrics.ui.LyricsTypeface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

internal object LyricsFontScale {
    const val Default = 1f
    private const val Units = 20
    private const val MinUnits = 15
    private const val MaxUnits = 25
    const val Min = MinUnits * 1f / Units
    const val Max = MaxUnits * 1f / Units
    const val Step = 1f / Units
    const val Intervals = MaxUnits - MinUnits
    val range = Min..Max

    fun snap(value: Float): Float {
        if (!value.isFinite()) return Default
        val index = ((value.coerceIn(Min, Max) - Min) / Step).roundToInt()
        return (MinUnits + index).toFloat() / Units
    }

    fun label(value: Float): String = "${snap(value).toString().removeSuffix(".0")}x"
}

enum class PlayerControlStyle(val displayName: String) {
    Default("默认"),
    Immersive("沉浸"),
}

enum class AccentColor(val displayName: String, val color: Color) {
    Default("默认", PaletteAccent),
    Orange("橙色", Orange500),
    Amber("琥珀", Amber500),
    Yellow("黄色", Yellow500),
    Lime("青柠", Lime500),
    Green("绿色", Green500),
    Emerald("翡翠", Emerald500),
    Teal("青色", Teal500),
    Cyan("天青", Cyan500),
    Sky("天蓝", Sky500),
    Blue("蓝色", Blue500),
    Indigo("靛蓝", Indigo500),
    Violet("紫罗兰", Violet500),
    Purple("紫色", Purple500),
    Fuchsia("品红", Fuchsia500),
    Pink("粉色", Pink500),
}

class PlayerUiPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PreferencesFile,
        Context.MODE_PRIVATE,
    )
    private val _playerControlStyle = MutableStateFlow(
        PlayerControlStyle.entries.firstOrNull {
            it.name == preferences.getString(KeyPlayerControlStyle, null)
        } ?: PlayerControlStyle.Default,
    )
    val playerControlStyle: StateFlow<PlayerControlStyle> = _playerControlStyle.asStateFlow()
    private val _lyricsBlurEnabled = MutableStateFlow(preferences.getBoolean(KeyLyricsBlur, true))
    val lyricsBlurEnabled: StateFlow<Boolean> = _lyricsBlurEnabled.asStateFlow()
    private val _lyricsFontScale = MutableStateFlow(
        LyricsFontScale.snap(preferences.getFloat(KeyLyricsFontScale, LyricsFontScale.Default)),
    )
    val lyricsFontScale: StateFlow<Float> = _lyricsFontScale.asStateFlow()
    private val _lyricsTypeface = MutableStateFlow(
        LyricsTypeface.entries.firstOrNull {
            it.name == preferences.getString(KeyLyricsTypeface, null)
        } ?: if (preferences.getBoolean(KeyLyricsTypefaceInter, false)) {
            LyricsTypeface.Inter
        } else {
            LyricsTypeface.System
        },
    )
    val lyricsTypeface: StateFlow<LyricsTypeface> = _lyricsTypeface.asStateFlow()
    private val _lyricsTranslationEnabled = MutableStateFlow(
        preferences.getBoolean(KeyLyricsTranslation, true),
    )
    val lyricsTranslationEnabled: StateFlow<Boolean> = _lyricsTranslationEnabled.asStateFlow()
    private val _lyricsWaitForBackgroundVocals = MutableStateFlow(
        preferences.getBoolean(KeyLyricsWaitForBackgroundVocals, false),
    )
    val lyricsWaitForBackgroundVocals: StateFlow<Boolean> = _lyricsWaitForBackgroundVocals.asStateFlow()
    private val _fluidBackgroundBlurDisabled = MutableStateFlow(
        preferences.getBoolean(KeyFluidBackgroundBlurDisabled, false),
    )
    val fluidBackgroundBlurDisabled: StateFlow<Boolean> = _fluidBackgroundBlurDisabled.asStateFlow()
    private val _audioVisualizationEnabled = MutableStateFlow(
        preferences.getBoolean(KeyAudioVisualization, true),
    )
    val audioVisualizationEnabled: StateFlow<Boolean> = _audioVisualizationEnabled.asStateFlow()
    private val _continuousTransitionsEnabled = MutableStateFlow(
        preferences.getBoolean(KeyContinuousTransitions, true),
    )
    val continuousTransitionsEnabled: StateFlow<Boolean> = _continuousTransitionsEnabled.asStateFlow()
    private val _accentColor = MutableStateFlow(
        AccentColor.entries.firstOrNull {
            it.name == preferences.getString(KeyAccentColor, null)
        } ?: AccentColor.Default,
    )
    val accentColor: StateFlow<AccentColor> = _accentColor.asStateFlow()
    private val _dynamicColorEnabled = MutableStateFlow(
        preferences.getBoolean(KeyDynamicColor, false),
    )
    val dynamicColorEnabled: StateFlow<Boolean> = _dynamicColorEnabled.asStateFlow()
    private val _listGradientBlurEnabled = MutableStateFlow(
        preferences.getBoolean(KeyListGradientBlur, true),
    )
    val listGradientBlurEnabled: StateFlow<Boolean> = _listGradientBlurEnabled.asStateFlow()
    private val _preservePitchEnabled = MutableStateFlow(
        preferences.getBoolean(KeyPreservePitch, true),
    )
    val preservePitchEnabled: StateFlow<Boolean> = _preservePitchEnabled.asStateFlow()
    private val _longPressSpeedEnabled = MutableStateFlow(
        preferences.getBoolean(KeyLongPressSpeed, true),
    )
    val longPressSpeedEnabled: StateFlow<Boolean> = _longPressSpeedEnabled.asStateFlow()

    fun setPlayerControlStyle(style: PlayerControlStyle) {
        if (style == _playerControlStyle.value) return
        preferences.edit { putString(KeyPlayerControlStyle, style.name) }
        _playerControlStyle.value = style
    }

    fun setLyricsBlurEnabled(enabled: Boolean) {
        if (enabled == _lyricsBlurEnabled.value) return
        preferences.edit { putBoolean(KeyLyricsBlur, enabled) }
        _lyricsBlurEnabled.value = enabled
    }

    fun setLyricsFontScale(scale: Float) {
        val snapped = LyricsFontScale.snap(scale)
        if (snapped == _lyricsFontScale.value) return
        preferences.edit { putFloat(KeyLyricsFontScale, snapped) }
        _lyricsFontScale.value = snapped
    }

    fun setLyricsTypeface(typeface: LyricsTypeface) {
        if (typeface == _lyricsTypeface.value) return
        preferences.edit {
            putString(KeyLyricsTypeface, typeface.name)
            putBoolean(KeyLyricsTypefaceInter, typeface == LyricsTypeface.Inter)
        }
        _lyricsTypeface.value = typeface
    }

    fun setLyricsTranslationEnabled(enabled: Boolean) {
        if (enabled == _lyricsTranslationEnabled.value) return
        preferences.edit { putBoolean(KeyLyricsTranslation, enabled) }
        _lyricsTranslationEnabled.value = enabled
    }

    fun setLyricsWaitForBackgroundVocals(enabled: Boolean) {
        if (enabled == _lyricsWaitForBackgroundVocals.value) return
        preferences.edit { putBoolean(KeyLyricsWaitForBackgroundVocals, enabled) }
        _lyricsWaitForBackgroundVocals.value = enabled
    }

    fun setFluidBackgroundBlurDisabled(disabled: Boolean) {
        if (disabled == _fluidBackgroundBlurDisabled.value) return
        preferences.edit { putBoolean(KeyFluidBackgroundBlurDisabled, disabled) }
        _fluidBackgroundBlurDisabled.value = disabled
    }

    fun setAudioVisualizationEnabled(enabled: Boolean) {
        if (enabled == _audioVisualizationEnabled.value) return
        preferences.edit { putBoolean(KeyAudioVisualization, enabled) }
        _audioVisualizationEnabled.value = enabled
    }

    fun setContinuousTransitionsEnabled(enabled: Boolean) {
        if (enabled == _continuousTransitionsEnabled.value) return
        preferences.edit { putBoolean(KeyContinuousTransitions, enabled) }
        _continuousTransitionsEnabled.value = enabled
    }

    fun setAccentColor(color: AccentColor) {
        if (color == _accentColor.value) return
        preferences.edit { putString(KeyAccentColor, color.name) }
        _accentColor.value = color
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        if (enabled == _dynamicColorEnabled.value) return
        preferences.edit { putBoolean(KeyDynamicColor, enabled) }
        _dynamicColorEnabled.value = enabled
    }

    fun setListGradientBlurEnabled(enabled: Boolean) {
        if (enabled == _listGradientBlurEnabled.value) return
        preferences.edit { putBoolean(KeyListGradientBlur, enabled) }
        _listGradientBlurEnabled.value = enabled
    }

    fun setPreservePitchEnabled(enabled: Boolean) {
        if (enabled == _preservePitchEnabled.value) return
        preferences.edit { putBoolean(KeyPreservePitch, enabled) }
        _preservePitchEnabled.value = enabled
    }

    fun setLongPressSpeedEnabled(enabled: Boolean) {
        if (enabled == _longPressSpeedEnabled.value) return
        preferences.edit { putBoolean(KeyLongPressSpeed, enabled) }
        _longPressSpeedEnabled.value = enabled
    }

    private companion object {
        const val PreferencesFile = "neomusic_player_ui"
        const val KeyPlayerControlStyle = "player_control_style"
        const val KeyLyricsBlur = "lyrics_blur_enabled"
        const val KeyLyricsFontScale = "lyrics_font_scale"
        const val KeyLyricsTypeface = "lyrics_typeface"
        const val KeyLyricsTypefaceInter = "lyrics_typeface_inter"
        const val KeyLyricsTranslation = "lyrics_translation_enabled"
        const val KeyLyricsWaitForBackgroundVocals = "lyrics_wait_for_background_vocals"
        const val KeyFluidBackgroundBlurDisabled = "fluid_background_blur_disabled"
        const val KeyAudioVisualization = "audio_visualization_enabled"
        const val KeyContinuousTransitions = "continuous_transitions_enabled"
        const val KeyAccentColor = "accent_color"
        const val KeyDynamicColor = "dynamic_color_enabled"
        const val KeyListGradientBlur = "list_gradient_blur_enabled"
        const val KeyPreservePitch = "preserve_pitch_enabled"
        const val KeyLongPressSpeed = "long_press_speed_enabled"
    }
}
