package com.mindtype.ai.keyboard.suggestions

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.math.min

class TrieNode {
    val children: MutableMap<Char, TrieNode> = mutableMapOf()
    var isEndOfWord: Boolean = false
    var frequency: Long = 0
}

class DynamicLanguageModel(private val context: Context) {

    private val root = TrieNode()
    private val biGramModel = mutableMapOf<String, MutableMap<String, Long>>()
    var isLoaded = false
        private set

    suspend fun loadDictionaryFromAssets() = withContext(Dispatchers.IO) {
        try {
            val inputStream = context.assets.open("dictionary.txt")
            val reader = BufferedReader(InputStreamReader(inputStream))

            var previousWord: String? = null

            reader.forEachLine { line ->
                val parts = line.lowercase().trim().split(Regex("\\s+"))
                if (parts.isNotEmpty()) {
                    val word = parts[0]
                    val freq = parts.getOrNull(1)?.toLongOrNull() ?: 1L

                    insertTrie(word, freq)

                    previousWord?.let { prev ->
                        val nextMap = biGramModel.getOrPut(prev) { mutableMapOf() }
                        nextMap[word] = (nextMap[word] ?: 0L) + freq
                    }
                    previousWord = word
                }
            }
            isLoaded = true
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun insertTrie(word: String, freq: Long) {
        var current = root
        for (ch in word) {
            current = current.children.getOrPut(ch) { TrieNode() }
        }
        current.isEndOfWord = true
        current.frequency += freq
    }

    fun completeCurrentWord(prefix: String, limit: Int = 3): List<String> {
        if (prefix.isBlank() || !isLoaded) return emptyList()
        val cleanPrefix = prefix.lowercase()
        var current = root

        var nodeExists = true
        for (ch in cleanPrefix) {
            current = current.children[ch] ?: run {
                nodeExists = false
                root
            }
            if (!nodeExists) break
        }

        val results = mutableListOf<Pair<String, Long>>()

        if (nodeExists) {
            collectWords(current, cleanPrefix, results)
        }

        // If direct prefix matching yields fewer results, run Fuzzy Correction (Edit Distance)
        if (results.size < limit) {
            val fuzzyMatches = mutableListOf<Pair<String, Long>>()
            collectFuzzyMatches(root, "", cleanPrefix, fuzzyMatches, maxDistance = 2)
            results.addAll(fuzzyMatches)
        }

        return results.distinctBy { it.first }
            .sortedByDescending { it.second }
            .map { it.first }
            .take(limit)
    }

    private fun collectWords(node: TrieNode, currentPrefix: String, results: MutableList<Pair<String, Long>>) {
        if (node.isEndOfWord) {
            results.add(Pair(currentPrefix, node.frequency))
        }
        for ((ch, child) in node.children) {
            collectWords(child, currentPrefix + ch, results)
        }
    }

    /**
     * Finds candidates within a max edit distance (handles typos like "secnario" -> "scenario")
     */
    private fun collectFuzzyMatches(
        node: TrieNode,
        currentWord: String,
        target: String,
        results: MutableList<Pair<String, Long>>,
        maxDistance: Int
    ) {
        if (node.isEndOfWord && currentWord.length >= target.length - 1) {
            val distance = computeLevenshteinDistance(currentWord, target)
            if (distance <= maxDistance) {
                // Adjust score based on edit distance penalty
                val adjustedScore = node.frequency / (distance + 1)
                results.add(Pair(currentWord, adjustedScore))
            }
        }

        if (currentWord.length > target.length + maxDistance) return

        for ((ch, child) in node.children) {
            collectFuzzyMatches(child, currentWord + ch, target, results, maxDistance)
        }
    }

    private fun computeLevenshteinDistance(s1: String, s2: String): Int {
        val dp = Array(s1.length + 1) { IntArray(s2.length + 1) }
        for (i in 0..s1.length) dp[i][0] = i
        for (j in 0..s2.length) dp[0][j] = j

        for (i in 1..s1.length) {
            for (j in 1..s2.length) {
                val cost = if (s1[i - 1] == s2[j - 1]) 0 else 1
                dp[i][j] = minOf(
                    dp[i - 1][j] + 1,
                    dp[i][j - 1] + 1,
                    dp[i - 1][j - 1] + cost
                )
            }
        }
        return dp[s1.length][s2.length]
    }

    fun predictNextWords(previousWord: String, limit: Int = 3): List<String> {
        if (!isLoaded) return emptyList()
        val cleanPrev = previousWord.lowercase().trim()
        val nextMap = biGramModel[cleanPrev] ?: return emptyList()

        return nextMap.entries
            .sortedByDescending { it.value }
            .map { it.key }
            .take(limit)
    }

    fun learnWord(prevWord: String?, currentWord: String) {
        val w2 = currentWord.lowercase().trim()
        if (w2.isBlank()) return

        insertTrie(w2, 10)

        prevWord?.let {
            val w1 = it.lowercase().trim()
            if (w1.isNotBlank()) {
                val nextMap = biGramModel.getOrPut(w1) { mutableMapOf() }
                nextMap[w2] = (nextMap[w2] ?: 0L) + 10
            }
        }
    }
}