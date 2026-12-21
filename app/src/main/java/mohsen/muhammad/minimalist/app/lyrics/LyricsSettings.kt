package mohsen.muhammad.minimalist.app.lyrics

import android.content.Context
import android.content.SharedPreferences

/**
 * Settings for lyrics display and behavior
 */
class LyricsSettings(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_WORD_HIGHLIGHT_ANIMATION = "word_highlight_animation"
        private const val KEY_PARTY_COLORS_ENABLED = "party_colors_enabled"
        private const val KEY_HIGHLIGHT_OPACITY = "highlight_opacity"
        private const val KEY_WORD_HIGHLIGHT_ENABLED = "word_highlight_enabled"
        private const val KEY_HIGHLIGHT_STYLE = "highlight_style"
    }

    /**
     * Whether word highlighting animation is enabled
     */
    var wordHighlightAnimationEnabled: Boolean
        get() = prefs.getBoolean(KEY_WORD_HIGHLIGHT_ANIMATION, true)
        set(value) = prefs.edit().putBoolean(KEY_WORD_HIGHLIGHT_ANIMATION, value).apply()

    /**
     * Whether party colors are enabled for multi-part lyrics
     */
    var partyColorsEnabled: Boolean
        get() = prefs.getBoolean(KEY_PARTY_COLORS_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_PARTY_COLORS_ENABLED, value).apply()

    /**
     * Opacity of word highlighting (0.0 to 1.0)
     */
    var highlightOpacity: Float
        get() = prefs.getFloat(KEY_HIGHLIGHT_OPACITY, 0.4f)
        set(value) = prefs.edit().putFloat(KEY_HIGHLIGHT_OPACITY, value.coerceIn(0f, 1f)).apply()

    /**
     * Whether word-level highlighting is enabled
     */
    var wordHighlightingEnabled: Boolean
        get() = prefs.getBoolean(KEY_WORD_HIGHLIGHT_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_WORD_HIGHLIGHT_ENABLED, value).apply()

    /**
     * How the sung part of the current line is highlighted
     */
    var highlightStyle: HighlightStyle
        get() = HighlightStyle.fromKey(prefs.getString(KEY_HIGHLIGHT_STYLE, null))
        set(value) = prefs.edit().putString(KEY_HIGHLIGHT_STYLE, value.name).apply()

    /**
     * Get highlight opacity as integer alpha value (0-255)
     */
    fun getHighlightAlpha(): Int = (highlightOpacity * 255).toInt()
}
