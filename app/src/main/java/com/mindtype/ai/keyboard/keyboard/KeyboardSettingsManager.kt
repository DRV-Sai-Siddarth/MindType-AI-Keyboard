package com.mindtype.ai.keyboard.keyboard

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream

data class KeyboardThemePreset(
    val name: String,
    val backgroundColor: Long,
    val keyColor: Long,
    val specialKeyColor: Long,
    val letterColor: Long
)

data class KeyboardSettings(
    val backgroundColor: Long = 0xFF000000L,
    val keyColor: Long = 0xFF1E1E24L,
    val specialKeyColor: Long = 0xFF26262EL,
    val letterColor: Long = 0xFFFFFFFFL,
    val isImageMode: Boolean = false,
    val backgroundImagePath: String? = null,
    val backgroundImageTimestamp: Long = 0L,
    val backgroundOverlayAlpha: Float = 0.35f,
    val soundEnabled: Boolean = false,
    val vibrateEnabled: Boolean = true,
    val autoCorrectEnabled: Boolean = false
)

class KeyboardSettingsManager(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settingsFlow = MutableStateFlow(loadSettings())
    val settingsFlow: StateFlow<KeyboardSettings> = _settingsFlow.asStateFlow()

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _settingsFlow.value = loadSettings()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun getSettings(): KeyboardSettings = _settingsFlow.value

    fun close() {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    private fun loadSettings(): KeyboardSettings {
        val bgFile = File(appContext.filesDir, BG_IMAGE_FILENAME)
        val hasImage = prefs.getBoolean(KEY_HAS_BG_IMAGE, false) && bgFile.exists()
        val imagePath = if (hasImage) bgFile.absolutePath else null

        return KeyboardSettings(
            backgroundColor = prefs.getLong(KEY_BG_COLOR, 0xFF000000L),
            keyColor = prefs.getLong(KEY_KEY_COLOR, 0xFF1E1E24L),
            specialKeyColor = prefs.getLong(KEY_SPECIAL_KEY_COLOR, 0xFF26262EL),
            letterColor = prefs.getLong(KEY_LETTER_COLOR, 0xFFFFFFFFL),
            isImageMode = hasImage,
            backgroundImagePath = imagePath,
            backgroundImageTimestamp = prefs.getLong(KEY_BG_IMAGE_TS, 0L),
            backgroundOverlayAlpha = prefs.getFloat(KEY_BG_OVERLAY_ALPHA, 0.35f),
            soundEnabled = prefs.getBoolean(KEY_SOUND_ENABLED, false),
            vibrateEnabled = prefs.getBoolean(KEY_VIBRATE_ENABLED, true),
            autoCorrectEnabled = prefs.getBoolean(KEY_AUTO_CORRECT_ENABLED, false)
        )
    }

    private fun deleteBackgroundImageInternal(editor: SharedPreferences.Editor) {
        val outFile = File(appContext.filesDir, BG_IMAGE_FILENAME)
        if (outFile.exists()) outFile.delete()
        editor.putBoolean(KEY_HAS_BG_IMAGE, false)
            .putLong(KEY_BG_IMAGE_TS, System.currentTimeMillis())
    }

    fun applyPreset(preset: KeyboardThemePreset) {
        val editor = prefs.edit()
        deleteBackgroundImageInternal(editor)
        editor.putLong(KEY_BG_COLOR, preset.backgroundColor)
            .putLong(KEY_KEY_COLOR, preset.keyColor)
            .putLong(KEY_SPECIAL_KEY_COLOR, preset.specialKeyColor)
            .putLong(KEY_LETTER_COLOR, preset.letterColor)
            .apply()
        _settingsFlow.value = loadSettings()
    }

    fun setBackgroundColor(colorArgb: Long) {
        val editor = prefs.edit()
        deleteBackgroundImageInternal(editor)
        editor.putLong(KEY_BG_COLOR, colorArgb).apply()
        _settingsFlow.value = loadSettings()
    }

    fun setKeyColor(colorArgb: Long) {
        val editor = prefs.edit()
        deleteBackgroundImageInternal(editor)
        editor.putLong(KEY_KEY_COLOR, colorArgb).apply()
        _settingsFlow.value = loadSettings()
    }

    fun setSpecialKeyColor(colorArgb: Long) {
        val editor = prefs.edit()
        deleteBackgroundImageInternal(editor)
        editor.putLong(KEY_SPECIAL_KEY_COLOR, colorArgb).apply()
        _settingsFlow.value = loadSettings()
    }

    fun setLetterColor(colorArgb: Long) {
        prefs.edit().putLong(KEY_LETTER_COLOR, colorArgb).apply()
        _settingsFlow.value = loadSettings()
    }

    fun setBackgroundOverlayAlpha(alpha: Float) {
        prefs.edit().putFloat(KEY_BG_OVERLAY_ALPHA, alpha.coerceIn(0f, 0.85f)).apply()
        _settingsFlow.value = loadSettings()
    }

    fun saveBackgroundImage(uri: Uri): Boolean {
        return try {
            val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOptions)
            }

            val maxDim = 1080
            var sampleSize = 1
            while (boundsOptions.outWidth / sampleSize > maxDim ||
                boundsOptions.outHeight / sampleSize > maxDim
            ) {
                sampleSize *= 2
            }

            val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val bitmap = appContext.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            } ?: return false

            val outFile = File(appContext.filesDir, BG_IMAGE_FILENAME)
            FileOutputStream(outFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            bitmap.recycle()

            prefs.edit()
                .putBoolean(KEY_HAS_BG_IMAGE, true)
                .putLong(KEY_BG_IMAGE_TS, System.currentTimeMillis())
                .apply()
            _settingsFlow.value = loadSettings()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun clearBackgroundImage() {
        val editor = prefs.edit()
        deleteBackgroundImageInternal(editor)
        editor.apply()
        _settingsFlow.value = loadSettings()
    }

    fun setSoundEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SOUND_ENABLED, enabled).apply()
        _settingsFlow.value = loadSettings()
    }

    fun setVibrateEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VIBRATE_ENABLED, enabled).apply()
        _settingsFlow.value = loadSettings()
    }

    fun setAutoCorrectEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CORRECT_ENABLED, enabled).apply()
        _settingsFlow.value = loadSettings()
    }

    companion object {
        private const val PREFS_NAME = "mindtype_keyboard_ui_settings"
        private const val BG_IMAGE_FILENAME = "keyboard_bg.jpg"

        private const val KEY_BG_COLOR = "bg_color"
        private const val KEY_KEY_COLOR = "key_color"
        private const val KEY_SPECIAL_KEY_COLOR = "special_key_color"
        private const val KEY_LETTER_COLOR = "letter_color"
        private const val KEY_HAS_BG_IMAGE = "has_bg_image"
        private const val KEY_BG_IMAGE_TS = "bg_image_ts"
        private const val KEY_BG_OVERLAY_ALPHA = "bg_overlay_alpha"
        private const val KEY_SOUND_ENABLED = "sound_enabled"
        private const val KEY_VIBRATE_ENABLED = "vibrate_enabled"
        private const val KEY_AUTO_CORRECT_ENABLED = "auto_correct_enabled"

        val THEME_PRESETS = listOf(
            KeyboardThemePreset(
                name = "AMOLED Black",
                backgroundColor = 0xFF000000L,
                keyColor = 0xFF1E1E24L,
                specialKeyColor = 0xFF26262EL,
                letterColor = 0xFFFFFFFFL
            ),
            KeyboardThemePreset(
                name = "Midnight Indigo",
                backgroundColor = 0xFF0D1117L,
                keyColor = 0xFF161B22L,
                specialKeyColor = 0xFF21262DL,
                letterColor = 0xFF58A6FFL
            ),
            KeyboardThemePreset(
                name = "Emerald Matrix",
                backgroundColor = 0xFF07130EL,
                keyColor = 0xFF10241BL,
                specialKeyColor = 0xFF183629L,
                letterColor = 0xFF69F0AEL
            ),
            KeyboardThemePreset(
                name = "Crimson Rose",
                backgroundColor = 0xFF1A0D12L,
                keyColor = 0xFF2C161FL,
                specialKeyColor = 0xFF3D1F2CL,
                letterColor = 0xFFFF80ABL
            ),
            KeyboardThemePreset(
                name = "Clean Light",
                backgroundColor = 0xFFE5E7EBL,
                keyColor = 0xFFFFFFFFL,
                specialKeyColor = 0xFFD1D5DBL,
                letterColor = 0xFF111827L
            )
        )

        val COLOR_SWATCHES = listOf(
            0xFF000000L,
            0xFF121212L,
            0xFF1E1E24L,
            0xFF26262EL,
            0xFF0D1B2AL,
            0xFF1B263BL,
            0xFF10241BL,
            0xFF2C161FL,
            0xFFE5E7EBL,
            0xFFFFFFFFL,
            0xFF536DFEL,
            0xFF00E5FFL,
            0xFF69F0AEL,
            0xFFFFD740L,
            0xFFFF80ABL,
            0xFFFF5252L
        )
    }
}