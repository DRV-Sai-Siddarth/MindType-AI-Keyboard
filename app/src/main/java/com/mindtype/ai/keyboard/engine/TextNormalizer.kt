package com.mindtype.ai.keyboard.engine

import java.text.Normalizer
import java.util.Locale

object TextNormalizer {
    const val MAX_TOKEN_LENGTH = 48
    private val WHITESPACE_REGEX = Regex("\\s+")

    data class EditorContext(
        val activePrefix: String,
        val previousWord: String?,
        val wordBeforePrevious: String?,
        val endsWithSentenceBoundary: Boolean
    )

    fun normalizeToken(raw: String): String {
        if (raw.isBlank()) return ""
        var needsNfkc = false
        for (i in raw.indices) {
            if (raw[i].code > 0x7F) {
                needsNfkc = true
                break
            }
        }
        val source = if (needsNfkc) Normalizer.normalize(raw, Normalizer.Form.NFKC) else raw
        val result = StringBuilder(minOf(source.length, MAX_TOKEN_LENGTH))
        for (i in source.indices) {
            if (result.length >= MAX_TOKEN_LENGTH) break
            val ch = source[i]
            if (isWordCharacter(ch) || isJoiner(ch)) {
                result.append(ch.lowercaseChar())
            }
        }
        var start = 0
        var end = result.length
        while (start < end && isJoiner(result[start])) start++
        while (end > start && isJoiner(result[end - 1])) end--
        return if (start == 0 && end == result.length) {
            result.toString()
        } else {
            result.substring(start, end)
        }
    }

    fun editorContext(textBeforeCursor: String): EditorContext {
        if (textBeforeCursor.isEmpty()) {
            return EditorContext("", null, null, endsWithSentenceBoundary = false)
        }
        val tokens = ArrayList<String>(4)
        val token = StringBuilder(24)
        var lastNonSpaceChar = '\u0000'

        for (i in textBeforeCursor.indices) {
            val ch = textBeforeCursor[i]
            if (!ch.isWhitespace()) {
                lastNonSpaceChar = ch
            }
            if (isWordCharacter(ch) || isJoiner(ch)) {
                if (token.length < MAX_TOKEN_LENGTH) {
                    token.append(ch)
                }
            } else if (token.isNotEmpty()) {
                val norm = normalizeToken(token.toString())
                if (norm.isNotEmpty()) tokens.add(norm)
                token.setLength(0)
            }
        }

        val hasActiveToken = token.isNotEmpty()
        if (hasActiveToken) {
            val norm = normalizeToken(token.toString())
            if (norm.isNotEmpty()) tokens.add(norm)
        }

        val active = if (hasActiveToken) tokens.lastOrNull().orEmpty() else ""
        val completedCount = tokens.size - if (active.isEmpty()) 0 else 1
        val endsSentence = !hasActiveToken &&
                (lastNonSpaceChar == '.' || lastNonSpaceChar == '!' || lastNonSpaceChar == '?')

        return EditorContext(
            activePrefix = active,
            previousWord = tokens.getOrNull(completedCount - 1),
            wordBeforePrevious = tokens.getOrNull(completedCount - 2),
            endsWithSentenceBoundary = endsSentence
        )
    }

    fun splitWhitespace(input: String): List<String> =
        if (input.isBlank()) emptyList() else input.trim().split(WHITESPACE_REGEX)

    fun isWordCharacter(character: Char): Boolean =
        character.isLetterOrDigit() || isCombiningMark(character)

    private fun isCombiningMark(character: Char): Boolean = when (Character.getType(character)) {
        Character.NON_SPACING_MARK.toInt(),
        Character.COMBINING_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt() -> true
        else -> false
    }

    private fun isJoiner(character: Char): Boolean =
        character == '\'' || character == '\u2019' || character == '-'
}