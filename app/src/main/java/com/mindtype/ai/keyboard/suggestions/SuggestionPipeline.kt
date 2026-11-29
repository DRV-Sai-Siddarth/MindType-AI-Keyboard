package com.mindtype.ai.keyboard.suggestions

import android.content.Context
import com.mindtype.ai.keyboard.engine.TextNormalizer
import com.mindtype.ai.keyboard.engine.db.UserLearningDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

enum class SuggestionType {
    WORD_COMPLETION,
    NEXT_WORD_PREDICTION,
    EMOJI
}

data class CandidateItem(
    val text: String,
    val type: SuggestionType,
    val score: Double = 0.0
)

class SuggestionPipeline(context: Context) {

    private val appContext = context.applicationContext
    private val offlineDb = OfflineLanguageDatabase(appContext)
    private val semanticEmojiEngine = SemanticEmojiEngine(appContext)
    private val userDao by lazy { UserLearningDatabase.getDao(appContext) }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loadMutex = Mutex()

    private val inMemoryFreqs = ConcurrentHashMap<String, Double>(4096)
    private val wordsByLength = ConcurrentHashMap<Int, CopyOnWriteArrayList<String>>()

    private val userUnigrams = ConcurrentHashMap<String, Int>()
    private val userBigrams = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()
    private val userTrigrams = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()

    @Volatile
    private var baseAssetsLoaded = false
    private val learnedEvents = AtomicInteger(0)

    fun warmUpAsync() {
        ioScope.launch {
            ensureResourcesLoaded()
        }
    }

    private suspend fun ensureResourcesLoaded() {
        if (baseAssetsLoaded && offlineDb.isAvailable()) return
        loadMutex.withLock {
            withContext(Dispatchers.IO) {
                offlineDb.ensureOpened()
                semanticEmojiEngine.ensureLoaded()
                if (!baseAssetsLoaded) {
                    loadFallbackDictionaryIfNeeded()
                    hydrateUserModelFromRoom()
                    baseAssetsLoaded = true
                }
            }
        }
    }

    private fun loadFallbackDictionaryIfNeeded() {
        if (offlineDb.isAvailable()) return
        try {
            appContext.assets.open("dictionary.txt").bufferedReader().useLines { lines ->
                var rank = 0
                for (rawLine in lines) {
                    if (rank >= MAX_FALLBACK_DICT_WORDS) break
                    val trimmed = rawLine.trim()
                    if (trimmed.isEmpty()) continue
                    val sepIdx = trimmed.indexOfFirst { it.isWhitespace() || it == ',' }
                    val rawWord = if (sepIdx > 0) trimmed.substring(0, sepIdx) else trimmed
                    val word = rawWord.lowercase(Locale.ROOT)
                    if (word.length in 1..24 && word.all { it.isLetter() || it == '\'' }) {
                        val explicitFreq = if (sepIdx > 0) {
                            trimmed.substring(sepIdx + 1).trim().toDoubleOrNull()
                        } else {
                            null
                        }
                        val freqScore = explicitFreq ?: (10000.0 / (1.0 + rank * 0.015))
                        registerInMemoryWord(word, freqScore)
                        rank++
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private suspend fun hydrateUserModelFromRoom() {
        try {
            userDao.getTopWords(2000).forEach { entity ->
                userUnigrams[entity.word] = entity.frequency
                registerInMemoryWord(entity.word, (inMemoryFreqs[entity.word] ?: 60.0) + entity.frequency * 25.0)
            }
            userDao.getTopBigrams(3000).forEach { entity ->
                userBigrams.getOrPut(entity.previousWord) { ConcurrentHashMap() }[entity.nextWord] = entity.frequency
            }
            userDao.getTopTrigrams(3000).forEach { entity ->
                val triKey = "${entity.firstWord} ${entity.secondWord}"
                userTrigrams.getOrPut(triKey) { ConcurrentHashMap() }[entity.nextWord] = entity.frequency
            }
        } catch (_: Exception) {
        }
    }

    private fun registerInMemoryWord(word: String, score: Double) {
        val existing = inMemoryFreqs[word]
        if (existing == null || score > existing) {
            inMemoryFreqs[word] = score
        }
        if (existing == null && inMemoryFreqs.size <= MAX_IN_MEMORY_WORDS) {
            wordsByLength.getOrPut(word.length) { CopyOnWriteArrayList() }.addIfAbsent(word)
        }
    }

    suspend fun processInput(textBeforeCursor: String): List<CandidateItem> = withContext(Dispatchers.Default) {
        if (textBeforeCursor.isEmpty()) {
            return@withContext defaultStarterSuggestions()
        }

        val endsWithSpace = textBeforeCursor.last().isWhitespace()
        val cleanText = textBeforeCursor.trimEnd()
        if (cleanText.isEmpty()) {
            return@withContext defaultStarterSuggestions()
        }

        ensureResourcesLoaded()

        val tokens = TextNormalizer.splitWhitespace(cleanText)
        if (tokens.isEmpty()) {
            defaultStarterSuggestions()
        } else if (endsWithSpace) {
            buildNextWordAndEmojiSuggestions(tokens)
        } else {
            buildWordCompletionAndEmojiSuggestions(tokens)
        }
    }

    fun learn(previousWord: String?, chosenWord: String, twoWordsAgo: String? = null) {
        val normChosen = TextNormalizer.normalizeToken(chosenWord)
        if (normChosen.isEmpty() || normChosen.any { it.isDigit() }) return

        val normPrev = previousWord?.let(TextNormalizer::normalizeToken)?.takeIf { it.isNotEmpty() }
        val normPrev2 = twoWordsAgo?.let(TextNormalizer::normalizeToken)?.takeIf { it.isNotEmpty() }

        userUnigrams[normChosen] = (userUnigrams[normChosen] ?: 0) + 1
        registerInMemoryWord(normChosen, (inMemoryFreqs[normChosen] ?: 60.0) + 30.0)

        if (normPrev != null) {
            val biMap = userBigrams.getOrPut(normPrev) { ConcurrentHashMap() }
            biMap[normChosen] = (biMap[normChosen] ?: 0) + 1

            if (normPrev2 != null) {
                val triKey = "$normPrev2 $normPrev"
                val triMap = userTrigrams.getOrPut(triKey) { ConcurrentHashMap() }
                triMap[normChosen] = (triMap[normChosen] ?: 0) + 1
            }
        }

        ioScope.launch {
            try {
                userDao.learn(firstWord = normPrev2, previousWord = normPrev, typedWord = normChosen)
                if (learnedEvents.incrementAndGet() % 128 == 0) {
                    userDao.pruneToBounds()
                }
            } catch (_: Exception) {
            }
        }
    }

    fun trimMemory(releaseAll: Boolean) {
        semanticEmojiEngine.releaseCache()
        if (releaseAll) {
            inMemoryFreqs.clear()
            wordsByLength.clear()
            baseAssetsLoaded = false
        }
    }

    fun close() {
        trimMemory(releaseAll = true)
        offlineDb.close()
        ioScope.cancel()
    }

    private fun buildWordCompletionAndEmojiSuggestions(tokens: List<String>): List<CandidateItem> {
        val currentRaw = tokens.last()
        val prevRaw = tokens.getOrNull(tokens.size - 2)

        val cleanPrefix = currentRaw.trimStart('"', '\'', '(', '[')
        if (cleanPrefix.isEmpty()) return defaultStarterSuggestions()

        val lowerPrefix = cleanPrefix.lowercase(Locale.ROOT)
        val prevLower = prevRaw?.trimEnd('.', ',', '!', '?')?.lowercase(Locale.ROOT)
        val isAllCaps = cleanPrefix.length > 1 && cleanPrefix.all { it.isUpperCase() }
        val isCapitalized = cleanPrefix.first().isUpperCase()

        val scoredCandidates = HashMap<String, Double>(32)

        CONTRACTION_MAP[lowerPrefix]?.let { expanded ->
            scoredCandidates[expanded] = 30000.0
        }

        if (offlineDb.isAvailable()) {
            offlineDb.queryPrefixCompletions(lowerPrefix, limit = 25).forEach { (word, dbFreq) ->
                val userBoost = (userUnigrams[word] ?: 0) * 240.0
                val bigramBoost = prevLower?.let { (userBigrams[it]?.get(word) ?: 0) * 520.0 } ?: 0.0
                val exactBoost = if (word == lowerPrefix) 1500.0 else 0.0
                val lengthPenalty = (word.length - lowerPrefix.length) * 14.0
                scoredCandidates[word] = dbFreq + userBoost + bigramBoost + exactBoost - lengthPenalty
            }
        }

        val freqSnapshot = inMemoryFreqs.entries.toList()
        for ((word, baseFreq) in freqSnapshot) {
            if (word.startsWith(lowerPrefix)) {
                val userBoost = (userUnigrams[word] ?: 0) * 240.0
                val bigramBoost = prevLower?.let { (userBigrams[it]?.get(word) ?: 0) * 520.0 } ?: 0.0
                val exactBoost = if (word == lowerPrefix) 1500.0 else 0.0
                val lengthPenalty = (word.length - lowerPrefix.length) * 14.0
                val total = baseFreq + userBoost + bigramBoost + exactBoost - lengthPenalty
                scoredCandidates[word] = maxOf(scoredCandidates[word] ?: 0.0, total)
            }
        }

        if (lowerPrefix.length >= 2 && scoredCandidates.size < 4) {
            val maxAllowedCost = if (lowerPrefix.length <= 4) 1.35 else 2.0
            val minLen = (lowerPrefix.length - 2).coerceAtLeast(2)
            val maxLen = lowerPrefix.length + 2

            val fuzzyPool = ArrayList<Pair<String, Double>>(200)
            if (offlineDb.isAvailable()) {
                fuzzyPool.addAll(offlineDb.queryCandidatePoolByLength(minLen, maxLen, limit = 160))
            } else {
                for (len in minLen..maxLen) {
                    val bucket = wordsByLength[len] ?: continue
                    for (i in 0 until minOf(bucket.size, 60)) {
                        val w = bucket[i]
                        fuzzyPool.add(w to (inMemoryFreqs[w] ?: 15.0))
                    }
                }
            }

            for ((candidateWord, baseFreq) in fuzzyPool) {
                if (candidateWord.startsWith(lowerPrefix)) continue
                val sameFirst = candidateWord.first() == lowerPrefix.first()
                val transposedFirst = candidateWord.length >= 2 &&
                        candidateWord[0] == lowerPrefix[1] &&
                        candidateWord[1] == lowerPrefix[0]
                if (!sameFirst && !transposedFirst) continue

                val editCost = weightedDamerauLevenshtein(lowerPrefix, candidateWord, maxAllowedCost)
                if (editCost <= maxAllowedCost) {
                    val userBoost = (userUnigrams[candidateWord] ?: 0) * 240.0
                    val typoScore = (baseFreq + userBoost) / (1.0 + editCost * 3.0)
                    scoredCandidates[candidateWord] = maxOf(
                        scoredCandidates[candidateWord] ?: 0.0,
                        typoScore
                    )
                }
            }
        }

        val sortedWords = scoredCandidates.entries
            .sortedByDescending { it.value }
            .take(5)
            .map { (word, score) ->
                val cased = applyCasing(word, isAllCaps, isCapitalized)
                CandidateItem(text = cased, type = SuggestionType.WORD_COMPLETION, score = score)
            }

        val contextForEmoji = ArrayList<String>(tokens.size).apply {
            for (i in 0 until tokens.size - 1) add(tokens[i])
            add(sortedWords.firstOrNull()?.text ?: lowerPrefix)
        }
        val semanticEmojis = semanticEmojiEngine.predictEmojis(contextForEmoji, topK = 2)
            .map { CandidateItem(text = it, type = SuggestionType.EMOJI, score = 500.0) }

        return buildList {
            if (sortedWords.isNotEmpty()) {
                add(sortedWords.first())
                addAll(semanticEmojis)
                addAll(sortedWords.drop(1))
            } else {
                add(CandidateItem(cleanPrefix, SuggestionType.WORD_COMPLETION, 1.0))
                addAll(semanticEmojis)
            }
        }.take(7)
    }

    private fun buildNextWordAndEmojiSuggestions(tokens: List<String>): List<CandidateItem> {
        val lastRaw = tokens.last()
        val endsSentence = lastRaw.endsWith(".") || lastRaw.endsWith("!") || lastRaw.endsWith("?")

        val w2 = lastRaw.trimEnd('.', ',', '!', '?', ';', ':').lowercase(Locale.ROOT)
        val w1 = tokens.getOrNull(tokens.size - 2)
            ?.trimEnd('.', ',', '!', '?', ';', ':')
            ?.lowercase(Locale.ROOT)

        if (endsSentence || w2.isEmpty()) {
            return defaultStarterSuggestions()
        }

        val nextScores = HashMap<String, Double>(24)

        if (!w1.isNullOrBlank()) {
            userTrigrams["$w1 $w2"]?.forEach { (w3, count) ->
                nextScores[w3] = (nextScores[w3] ?: 0.0) + (count * 950.0)
            }
            offlineDb.queryTrigramNextWords(w1, w2, limit = 6).forEach { (w3, freq) ->
                nextScores[w3] = (nextScores[w3] ?: 0.0) + (freq * 14.0)
            }
        }

        userBigrams[w2]?.forEach { (nextWord, count) ->
            nextScores[nextWord] = (nextScores[nextWord] ?: 0.0) + (count * 520.0)
        }

        offlineDb.queryBigramNextWords(w2, limit = 6).forEach { (nextWord, freq) ->
            nextScores[nextWord] = (nextScores[nextWord] ?: 0.0) + (freq * 4.5)
        }

        if (nextScores.size < 3) {
            FALLBACK_GLUE_WORDS.forEachIndexed { idx, fallback ->
                if (fallback != w2) {
                    nextScores.putIfAbsent(fallback, 35.0 - idx * 4.0)
                }
            }
        }

        val wordPredictions = nextScores.entries
            .sortedByDescending { it.value }
            .take(4)
            .map { (word, score) ->
                val formatted = if (word == "i") "I" else word
                CandidateItem(text = formatted, type = SuggestionType.NEXT_WORD_PREDICTION, score = score)
            }

        val emojiPredictions = semanticEmojiEngine.predictEmojis(tokens, topK = 3)
            .map { CandidateItem(text = it, type = SuggestionType.EMOJI, score = 450.0) }

        return buildList {
            addAll(wordPredictions.take(2))
            addAll(emojiPredictions)
            addAll(wordPredictions.drop(2))
        }.take(7)
    }

    private fun defaultStarterSuggestions(): List<CandidateItem> = DEFAULT_STARTERS

    private fun weightedDamerauLevenshtein(
        source: String,
        target: String,
        maxCost: Double
    ): Double {
        val m = source.length
        val n = target.length
        if (abs(m - n) > 2) return maxCost + 1.0

        val dp = Array(m + 1) { DoubleArray(n + 1) }
        for (i in 0..m) dp[i][0] = i.toDouble()
        for (j in 0..n) dp[0][j] = j.toDouble()

        for (i in 1..m) {
            var rowMin = Double.MAX_VALUE
            for (j in 1..n) {
                val subCost = if (source[i - 1] == target[j - 1]) {
                    0.0
                } else {
                    keySubstitutionCost(source[i - 1], target[j - 1])
                }

                var best = min(
                    dp[i - 1][j] + 1.0,
                    min(
                        dp[i][j - 1] + 1.0,
                        dp[i - 1][j - 1] + subCost
                    )
                )

                if (i > 1 && j > 1 &&
                    source[i - 1] == target[j - 2] &&
                    source[i - 2] == target[j - 1]
                ) {
                    best = min(best, dp[i - 2][j - 2] + 0.45)
                }

                dp[i][j] = best
                if (best < rowMin) rowMin = best
            }
            if (rowMin > maxCost) return maxCost + 1.0
        }
        return dp[m][n]
    }

    private fun keySubstitutionCost(c1: Char, c2: Char): Double {
        val p1 = QWERTY_COORDS[c1] ?: return 1.0
        val p2 = QWERTY_COORDS[c2] ?: return 1.0
        val dist = hypot((p1.first - p2.first).toDouble(), (p1.second - p2.second).toDouble())
        return when {
            dist <= 1.15 -> 0.40
            dist <= 1.85 -> 0.70
            else -> 1.0
        }
    }

    private fun applyCasing(word: String, isAllCaps: Boolean, isCapitalized: Boolean): String {
        if (word == "i" || word.startsWith("i'")) {
            return word.replaceFirstChar { it.uppercase(Locale.ROOT) }
        }
        return when {
            isAllCaps -> word.uppercase(Locale.ROOT)
            isCapitalized -> word.replaceFirstChar { it.uppercase(Locale.ROOT) }
            else -> word
        }
    }

    companion object {
        private const val MAX_FALLBACK_DICT_WORDS = 4_000
        private const val MAX_IN_MEMORY_WORDS = 8_000

        private val FALLBACK_GLUE_WORDS = listOf("the", "to", "and", "is", "for", "in", "that")

        private val DEFAULT_STARTERS = listOf(
            CandidateItem("I", SuggestionType.NEXT_WORD_PREDICTION, 100.0),
            CandidateItem("The", SuggestionType.NEXT_WORD_PREDICTION, 90.0),
            CandidateItem("Hi", SuggestionType.NEXT_WORD_PREDICTION, 85.0),
            CandidateItem("😊", SuggestionType.EMOJI, 80.0),
            CandidateItem("Thanks", SuggestionType.NEXT_WORD_PREDICTION, 75.0),
            CandidateItem("👍", SuggestionType.EMOJI, 70.0)
        )

        private val QWERTY_COORDS: Map<Char, Pair<Float, Float>> = mapOf(
            'q' to (0f to 0f), 'w' to (1f to 0f), 'e' to (2f to 0f), 'r' to (3f to 0f), 't' to (4f to 0f),
            'y' to (5f to 0f), 'u' to (6f to 0f), 'i' to (7f to 0f), 'o' to (8f to 0f), 'p' to (9f to 0f),
            'a' to (0.5f to 1f), 's' to (1.5f to 1f), 'd' to (2.5f to 1f), 'f' to (3.5f to 1f), 'g' to (4.5f to 1f),
            'h' to (5.5f to 1f), 'j' to (6.5f to 1f), 'k' to (7.5f to 1f), 'l' to (8.5f to 1f),
            'z' to (1.5f to 2f), 'x' to (2.5f to 2f), 'c' to (3.5f to 2f), 'v' to (4.5f to 2f),
            'b' to (5.5f to 2f), 'n' to (6.5f to 2f), 'm' to (7.5f to 2f)
        )

        private val CONTRACTION_MAP = mapOf(
            "im" to "I'm",
            "ive" to "I've",
            "id" to "I'd",
            "ill" to "I'll",
            "dont" to "don't",
            "doesnt" to "doesn't",
            "didnt" to "didn't",
            "cant" to "can't",
            "couldnt" to "couldn't",
            "wouldnt" to "wouldn't",
            "shouldnt" to "shouldn't",
            "wont" to "won't",
            "isnt" to "isn't",
            "arent" to "aren't",
            "wasnt" to "wasn't",
            "werent" to "weren't",
            "havent" to "haven't",
            "hasnt" to "hasn't",
            "youre" to "you're",
            "youve" to "you've",
            "youll" to "you'll",
            "theyre" to "they're",
            "theyve" to "they've",
            "weve" to "we've",
            "hes" to "he's",
            "shes" to "she's",
            "thats" to "that's",
            "whats" to "what's",
            "lets" to "let's"
        )
    }
}