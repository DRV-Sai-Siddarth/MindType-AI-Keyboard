package com.mindtype.ai.keyboard.suggestions

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.sqrt

class SemanticEmojiEngine(context: Context) {

    private val appContext = context.applicationContext
    private val loadLock = Any()

    @Volatile
    private var isLoaded = false

    @Volatile
    private var embedDim = 0

    @Volatile
    private var wordIndexMap: Map<String, Int> = emptyMap()

    @Volatile
    private var flatWordVectors = FloatArray(0)

    @Volatile
    private var emojiLabels = emptyArray<String>()

    @Volatile
    private var flatEmojiVectors = FloatArray(0)

    fun ensureLoaded() {
        if (isLoaded) return
        synchronized(loadLock) {
            if (isLoaded) return
            try {
                val assets = appContext.assets.list("") ?: return
                if ("vocab_vectors.bin" !in assets || "emoji_semantic.bin" !in assets) return

                val (wMap, wVecs, dimW) = readFlatWordVectors("vocab_vectors.bin")
                val (eLabels, eVecs, dimE) = readFlatEmojiVectors("emoji_semantic.bin")

                if (dimW > 0 && dimW == dimE) {
                    embedDim = dimW
                    wordIndexMap = wMap
                    flatWordVectors = wVecs
                    emojiLabels = eLabels
                    flatEmojiVectors = eVecs
                    isLoaded = true
                }
            } catch (_: Throwable) {
                releaseCache()
            }
        }
    }

    fun releaseCache() {
        synchronized(loadLock) {
            isLoaded = false
            embedDim = 0
            wordIndexMap = emptyMap()
            flatWordVectors = FloatArray(0)
            emojiLabels = emptyArray()
            flatEmojiVectors = FloatArray(0)
        }
    }

    private fun readFlatWordVectors(assetName: String): Triple<HashMap<String, Int>, FloatArray, Int> {
        val bytes = appContext.assets.open(assetName).use { it.readBytes() }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = buffer.int
        val dim = buffer.int

        val map = HashMap<String, Int>(count)
        val flat = FloatArray(count * dim)

        for (i in 0 until count) {
            val strLen = buffer.get().toInt() and 0xFF
            val strBytes = ByteArray(strLen)
            buffer.get(strBytes)
            val word = String(strBytes, Charsets.UTF_8)
            map[word] = i

            val offset = i * dim
            for (d in 0 until dim) {
                flat[offset + d] = buffer.float
            }
        }
        return Triple(map, flat, dim)
    }

    private fun readFlatEmojiVectors(assetName: String): Triple<Array<String>, FloatArray, Int> {
        val bytes = appContext.assets.open(assetName).use { it.readBytes() }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = buffer.int
        val dim = buffer.int

        val labels = Array(count) { "" }
        val flat = FloatArray(count * dim)

        for (i in 0 until count) {
            val strLen = buffer.get().toInt() and 0xFF
            val strBytes = ByteArray(strLen)
            buffer.get(strBytes)
            labels[i] = String(strBytes, Charsets.UTF_8)

            val offset = i * dim
            for (d in 0 until dim) {
                flat[offset + d] = buffer.float
            }
        }
        return Triple(labels, flat, dim)
    }

    fun predictEmojis(recentWords: List<String>, topK: Int = 3): List<String> {
        val dim = embedDim
        val labels = emojiLabels
        val wordVecs = flatWordVectors
        val emojiVecs = flatEmojiVectors
        val indexMap = wordIndexMap

        if (!isLoaded || dim == 0 || labels.isEmpty()) {
            return fallbackContextualEmojis(recentWords, topK)
        }

        val startIdx = (recentWords.size - 4).coerceAtLeast(0)
        val contextVec = FloatArray(dim)
        var matchedTokens = 0

        for (i in startIdx until recentWords.size) {
            val token = recentWords[i]
                .trimEnd('.', ',', '!', '?', ';', ':')
                .lowercase(Locale.ROOT)
            if (token.isEmpty()) continue

            val weight = 1.0f + ((i - startIdx) * 0.35f)
            val wordIdx = indexMap[token] ?: stemIndexLookup(indexMap, token)
            if (wordIdx != null) {
                val baseOffset = wordIdx * dim
                for (d in 0 until dim) {
                    contextVec[d] += wordVecs[baseOffset + d] * weight
                }
                matchedTokens++
            }
        }

        if (matchedTokens == 0) return emptyList()

        var normSq = 0f
        for (d in 0 until dim) normSq += contextVec[d] * contextVec[d]
        val norm = sqrt(normSq)
        if (norm < 1e-6f) return emptyList()
        for (d in 0 until dim) contextVec[d] /= norm

        val scored = ArrayList<Pair<String, Float>>(8)
        for (i in labels.indices) {
            val offset = i * dim
            var dot = 0f
            for (d in 0 until dim) {
                dot += contextVec[d] * emojiVecs[offset + d]
            }
            if (dot >= 0.34f) {
                scored.add(labels[i] to dot)
            }
        }

        return scored
            .sortedByDescending { it.second }
            .take(topK)
            .map { it.first }
    }

    private fun stemIndexLookup(indexMap: Map<String, Int>, token: String): Int? {
        if (token.length > 5 && token.endsWith("ing")) {
            indexMap[token.dropLast(3)]?.let { return it }
            indexMap[token.dropLast(3) + "e"]?.let { return it }
        }
        if (token.length > 4 && token.endsWith("ed")) {
            indexMap[token.dropLast(2)]?.let { return it }
            indexMap[token.dropLast(1)]?.let { return it }
        }
        if (token.length > 3 && token.endsWith("s")) {
            indexMap[token.dropLast(1)]?.let { return it }
        }
        return null
    }

    private fun fallbackContextualEmojis(recentWords: List<String>, topK: Int): List<String> {
        val last = recentWords.lastOrNull()
            ?.trimEnd('.', ',', '!', '?', ';', ':')
            ?.lowercase(Locale.ROOT)
            ?: return emptyList()

        return STARTER_EMOJI_MAP[last]?.take(topK).orEmpty()
    }

    companion object {
        private val STARTER_EMOJI_MAP = mapOf(
            "hi" to listOf("👋", "😊"),
            "hello" to listOf("👋", "😊"),
            "thanks" to listOf("🙏", "😊"),
            "happy" to listOf("😊", "🥳"),
            "love" to listOf("❤️", "😍"),
            "laugh" to listOf("😂", "🤣"),
            "sad" to listOf("😢", "😔"),
            "tired" to listOf("😴", "🥱"),
            "coffee" to listOf("☕", "🧋"),
            "party" to listOf("🥳", "🎉")
        )
    }
}