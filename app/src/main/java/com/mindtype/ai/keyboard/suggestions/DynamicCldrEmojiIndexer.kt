package com.mindtype.ai.keyboard.suggestions


import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader

class DynamicCldrEmojiIndexer(private val context: Context) {

    private val keywordToEmojiIndex = mutableMapOf<String, MutableSet<String>>()

    init {
        parseOfficialUnicodeFile()
    }

    private fun parseOfficialUnicodeFile() {
        try {
            val inputStream = context.assets.open("annotations.json")
            val jsonString = BufferedReader(InputStreamReader(inputStream)).use { it.readText() }

            val rootObj = JSONObject(jsonString)
            val annotationsObj = rootObj.getJSONObject("annotations").getJSONObject("annotations")

            val emojiKeys = annotationsObj.keys()
            while (emojiKeys.hasNext()) {
                val emoji = emojiKeys.next()
                val emojiData = annotationsObj.getJSONObject(emoji)
                val defaultTags = emojiData.optJSONArray("default") ?: continue

                for (i in 0 until defaultTags.length()) {
                    val tag = defaultTags.getString(i).lowercase().trim()
                    val words = tag.split(Regex("\\s+"))

                    (words + tag).forEach { keyword ->
                        if (keyword.length > 1) {
                            keywordToEmojiIndex.getOrPut(keyword) { mutableSetOf() }.add(emoji)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun searchEmojis(query: String, maxResults: Int = 3): List<String> {
        if (query.isBlank()) return emptyList()
        val cleanQuery = query.lowercase().trim()
        val results = mutableSetOf<String>()

        keywordToEmojiIndex.keys
            .filter { key -> key.startsWith(cleanQuery) }
            .forEach { matchedKey ->
                keywordToEmojiIndex[matchedKey]?.let { results.addAll(it) }
            }

        return results.take(maxResults)
    }
}