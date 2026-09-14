package com.mindtype.ai.keyboard.suggestions

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

enum class SuggestionType { WORD_COMPLETION, NEXT_WORD_PREDICTION, EMOJI }

data class CandidateItem(
    val text: String,
    val type: SuggestionType
)

class SuggestionPipeline(context: Context) {

    private val emojiIndexer = DynamicCldrEmojiIndexer(context)
    private val languageModel = DynamicLanguageModel(context)

    init {
        CoroutineScope(Dispatchers.IO).launch {
            languageModel.loadDictionaryFromAssets()
        }
    }

    fun processInput(currentText: String): List<CandidateItem> {
        if (currentText.isEmpty()) return emptyList()

        val results = mutableListOf<CandidateItem>()
        val endsWithSpace = currentText.endsWith(" ")
        val tokens = currentText.trim().split(Regex("\\s+"))
        val lastToken = tokens.lastOrNull() ?: ""

        if (endsWithSpace) {
            // Predict Next Word + Contextual Emojis
            val nextWords = languageModel.predictNextWords(lastToken, limit = 2)
            nextWords.forEach { word ->
                results.add(CandidateItem(word, SuggestionType.NEXT_WORD_PREDICTION))
            }

            val emojis = emojiIndexer.searchEmojis(lastToken, maxResults = 2)
            emojis.forEach { emoji ->
                results.add(CandidateItem(emoji, SuggestionType.EMOJI))
            }
        } else {
            // Auto-complete Word + Prefix Emojis
            val completions = languageModel.completeCurrentWord(lastToken, limit = 2)
            completions.forEach { word ->
                if (word != lastToken.lowercase()) {
                    results.add(CandidateItem(word, SuggestionType.WORD_COMPLETION))
                }
            }

            val emojis = emojiIndexer.searchEmojis(lastToken, maxResults = 2)
            emojis.forEach { emoji ->
                results.add(CandidateItem(emoji, SuggestionType.EMOJI))
            }
        }

        return results
    }

    fun learn(prevWord: String?, typedWord: String) {
        languageModel.learnWord(prevWord, typedWord)
    }
}