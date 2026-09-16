package com.mindtype.ai.keyboard.suggestions

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.min

class DynamicLanguageModel(private val context: Context) {

    private val nonAlphaRegex = Regex("[^a-zA-Z]")

    private class FastTrieNode {
        var isEndOfWord: Boolean = false
        var frequency: Int = 0
        val children: Array<FastTrieNode?> = arrayOfNulls(26)
    }

    private val root = FastTrieNode()
    private val dictionaryWords = CopyOnWriteArrayList<String>()
    private val bigramMap = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()

    suspend fun loadDictionaryFromAssets(fileName: String = "dictionary.txt") = withContext(Dispatchers.IO) {
        try {
            context.assets.open(fileName).use { inputStream ->
                BufferedReader(InputStreamReader(inputStream)).use { reader ->
                    var line: String? = reader.readLine()
                    while (line != null) {
                        val cleanLine = line.trim()
                        if (cleanLine.isNotEmpty()) {
                            val parts = cleanLine.split(",")
                            val rawWord = parts[0]
                            val freq = if (parts.size > 1) parts[1].toIntOrNull() ?: 1 else 1

                            val word = nonAlphaRegex.replace(rawWord, "").lowercase()
                            if (word.length >= 2 || word == "a" || word == "i") {
                                insertTrie(word, freq)
                                if (!dictionaryWords.contains(word)) {
                                    dictionaryWords.add(word)
                                }
                            }
                        }
                        line = reader.readLine()
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    @Synchronized
    private fun insertTrie(word: String, frequency: Int) {
        var current = root
        for (char in word) {
            val index = char - 'a'
            if (index in 0..25) {
                if (current.children[index] == null) {
                    current.children[index] = FastTrieNode()
                }
                current = current.children[index]!!
            }
        }
        current.isEndOfWord = true
        current.frequency = (current.frequency + frequency).coerceAtMost(100000)
    }

    fun isExactWordInDictionary(word: String): Boolean {
        val clean = nonAlphaRegex.replace(word, "").lowercase()
        var current = root
        for (char in clean) {
            val index = char - 'a'
            if (index !in 0..25 || current.children[index] == null) return false
            current = current.children[index]!!
        }
        return current.isEndOfWord
    }

    fun completeCurrentWord(prefix: String, limit: Int = 3): List<String> {
        val cleanPrefix = prefix.lowercase()
        if (cleanPrefix.isEmpty()) return emptyList()

        var current = root
        for (char in cleanPrefix) {
            val index = char - 'a'
            if (index !in 0..25 || current.children[index] == null) {
                return emptyList()
            }
            current = current.children[index]!!
        }

        val results = mutableListOf<Pair<String, Int>>()
        collectWords(current, StringBuilder(cleanPrefix), results)

        return results
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    fun correctSpelling(misspelledWord: String, limit: Int = 3): List<String> {
        val target = misspelledWord.lowercase()
        if (target.length < 2) return emptyList()

        val candidates = mutableListOf<Pair<String, Int>>()

        for (word in dictionaryWords) {
            if (kotlin.math.abs(word.length - target.length) <= 2) {
                val distance = computeLevenshteinDistance(target, word)
                // Allow distance up to 2 for short words so "teh" -> "the" works correctly
                val maxAllowedDistance = if (target.length <= 3) 2 else 2

                if (distance in 1..maxAllowedDistance) {
                    candidates.add(Pair(word, distance))
                }
            }
        }

        return candidates
            .sortedWith(compareBy({ it.second }, { it.first.length }))
            .take(limit)
            .map { it.first }
    }

    fun predictNextWords(previousWord: String, limit: Int = 3): List<String> {
        val cleanPrev = nonAlphaRegex.replace(previousWord, "").lowercase()
        if (cleanPrev.isEmpty()) return emptyList()

        val nextWordsMap = bigramMap[cleanPrev] ?: return emptyList()

        return nextWordsMap.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key }
    }

    fun learnWord(previousWord: String?, typedWord: String) {
        val cleanNext = nonAlphaRegex.replace(typedWord, "").lowercase()
        if (cleanNext.isEmpty()) return

        insertTrie(cleanNext, 50)
        if (!dictionaryWords.contains(cleanNext)) {
            dictionaryWords.add(cleanNext)
        }

        if (!previousWord.isNullOrEmpty()) {
            val cleanPrev = nonAlphaRegex.replace(previousWord, "").lowercase()
            if (cleanPrev.isNotEmpty()) {
                val nextMap = bigramMap.getOrPut(cleanPrev) { ConcurrentHashMap() }
                nextMap.compute(cleanNext) { _, currentFreq -> (currentFreq ?: 0) + 10 }
            }
        }
    }

    private fun collectWords(
        node: FastTrieNode,
        currentWord: StringBuilder,
        results: MutableList<Pair<String, Int>>
    ) {
        if (node.isEndOfWord) {
            results.add(Pair(currentWord.toString(), node.frequency))
        }
        for (i in 0 until 26) {
            val child = node.children[i]
            if (child != null) {
                currentWord.append(('a' + i))
                collectWords(child, currentWord, results)
                currentWord.deleteCharAt(currentWord.length - 1)
            }
        }
    }

    private fun computeLevenshteinDistance(lhs: CharSequence, rhs: CharSequence): Int {
        val lhsLen = lhs.length
        val rhsLen = rhs.length

        var cost = IntArray(lhsLen + 1) { it }
        var newCost = IntArray(lhsLen + 1)

        for (i in 1..rhsLen) {
            newCost[0] = i
            for (j in 1..lhsLen) {
                val match = if (lhs[j - 1] == rhs[i - 1]) 0 else 1
                val costReplace = cost[j - 1] + match
                val costInsert = cost[j] + 1
                val costDelete = newCost[j - 1] + 1

                newCost[j] = min(min(costInsert, costDelete), costReplace)
            }
            val swap = cost
            cost = newCost
            newCost = swap
        }
        return cost[lhsLen]
    }
}