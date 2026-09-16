package com.mindtype.ai.keyboard.suggestions

import android.content.Context

enum class SuggestionType { WORD_COMPLETION, NEXT_WORD_PREDICTION, EMOJI }

data class CandidateItem(
    val text: String,
    val type: SuggestionType
)

class SuggestionPipeline(context: Context) {

    private val emojiIndexer = DynamicCldrEmojiIndexer(context)
    private val languageModel = DynamicLanguageModel(context)

    suspend fun loadDictionaryFromAssets(fileName: String = "dictionary.txt") {
        languageModel.loadDictionaryFromAssets(fileName)
    }

    fun processInput(currentText: String): List<CandidateItem> {
        if (currentText.isEmpty()) return emptyList()

        val results = mutableListOf<CandidateItem>()
        val endsWithSpace = currentText.endsWith(" ")
        val tokens = currentText.trim().split(Regex("\\s+"))
        val lastToken = tokens.lastOrNull().orEmpty()

        if (endsWithSpace) {
            // NEXT WORD PREDICTION
            if (lastToken.isNotEmpty()) {
                val nextWords = languageModel.predictNextWords(lastToken, limit = 3)
                nextWords.forEach { word ->
                    results.add(CandidateItem(word, SuggestionType.NEXT_WORD_PREDICTION))
                }

                val emojis = emojiIndexer.searchEmojis(lastToken, maxResults = 2)
                emojis.forEach { emoji ->
                    results.add(CandidateItem(emoji, SuggestionType.EMOJI))
                }
            }
        } else {
            // WORD COMPLETION + AUTO CORRECTION
            if (lastToken.isNotEmpty()) {
                val isExactWord = languageModel.isExactWordInDictionary(lastToken)

                if (!isExactWord) {
                    // Step A: Check for fuzzy spelling corrections first if word has typos
                    val corrections = languageModel.correctSpelling(lastToken, limit = 2)
                    corrections.forEach { word ->
                        results.add(CandidateItem(word, SuggestionType.WORD_COMPLETION))
                    }
                }

                // Step B: Prefix completion matches
                val completions = languageModel.completeCurrentWord(lastToken, limit = 3)
                completions.forEach { word ->
                    if (word != lastToken.lowercase() && results.none { it.text == word }) {
                        results.add(CandidateItem(word, SuggestionType.WORD_COMPLETION))
                    }
                }

                val emojis = emojiIndexer.searchEmojis(lastToken, maxResults = 1)
                emojis.forEach { emoji ->
                    results.add(CandidateItem(emoji, SuggestionType.EMOJI))
                }
            }
        }

        return results
    }

    fun learn(prevWord: String?, typedWord: String) {
        languageModel.learnWord(prevWord, typedWord)
    }
}