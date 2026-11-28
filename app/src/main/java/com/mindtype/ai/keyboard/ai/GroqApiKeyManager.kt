package com.mindtype.ai.keyboard.ai

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class GroqApiKeyManager(context: Context) {

    private val appContext = context.applicationContext

    private fun createPrefs(): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            EncryptedSharedPreferences.create(
                appContext,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            appContext.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    fun saveApiKey(apiKey: String) {
        createPrefs().edit()
            .putString(KEY_GROQ_API_KEY, apiKey.trim())
            .apply()
    }

    fun getApiKey(): String? {
        return createPrefs().getString(KEY_GROQ_API_KEY, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    fun hasApiKey(): Boolean = getApiKey() != null

    fun clearApiKey() {
        createPrefs().edit()
            .remove(KEY_GROQ_API_KEY)
            .apply()
    }

    fun saveModel(modelId: String) {
        createPrefs().edit()
            .putString(KEY_GROQ_MODEL, modelId.trim())
            .apply()
    }

    fun getModel(): String {
        val saved = createPrefs().getString(KEY_GROQ_MODEL, DEFAULT_MODEL)
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_MODEL

        return if (saved in RETIRED_OR_LOCKED_MODELS) {
            saveModel(DEFAULT_MODEL)
            DEFAULT_MODEL
        } else {
            saved
        }
    }

    fun saveTargetLanguage(language: String) {
        createPrefs().edit()
            .putString(KEY_TARGET_LANGUAGE, language.trim())
            .apply()
    }

    fun getTargetLanguage(): String {
        return createPrefs().getString(KEY_TARGET_LANGUAGE, DEFAULT_TARGET_LANGUAGE)
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_TARGET_LANGUAGE
    }

    companion object {
        private const val PREFS_NAME = "mindtype_secure_groq_prefs"
        private const val FALLBACK_PREFS_NAME = "mindtype_groq_prefs_fallback"
        private const val KEY_GROQ_API_KEY = "groq_api_key"
        private const val KEY_GROQ_MODEL = "groq_model"
        private const val KEY_TARGET_LANGUAGE = "target_language"

        const val DEFAULT_MODEL = "openai/gpt-oss-20b"
        const val DEFAULT_TARGET_LANGUAGE = "English"

        val DEFAULT_AVAILABLE_MODELS = listOf(
            "openai/gpt-oss-20b",
            "openai/gpt-oss-120b",
            "qwen/qwen3.8-27b"
        )

        val SUPPORTED_LANGUAGES = listOf(
            "English",
            "Telugu",
            "Hindi",
            "Spanish",
            "French",
            "German",
            "Japanese",
            "Arabic",
            "Tamil",
            "Korean"
        )

        private val RETIRED_OR_LOCKED_MODELS = setOf(
            "gemma2-9b-it",
            "gemma-7b-it",
            "llama-3.1-8b-instant",
            "llama-3.3-70b-versatile"
        )
    }
}