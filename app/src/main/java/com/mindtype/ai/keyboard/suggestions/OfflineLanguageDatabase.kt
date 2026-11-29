package com.mindtype.ai.keyboard.suggestions

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.FileOutputStream

class OfflineLanguageDatabase(context: Context) {

    private val appContext = context.applicationContext

    @Volatile
    private var db: SQLiteDatabase? = null

    @Volatile
    private var isOpening = false

    fun ensureOpened() {
        if (db?.isOpen == true || isOpening) return
        synchronized(this) {
            if (db?.isOpen == true || isOpening) return
            isOpening = true
        }
        try {
            val targetFile = File(appContext.filesDir, DB_NAME)
            val assetList = appContext.assets.list("") ?: emptyArray()
            if (DB_NAME in assetList) {
                val assetSize = try {
                    appContext.assets.openFd(DB_NAME).length
                } catch (_: Exception) {
                    -1L
                }

                val needsCopy = !targetFile.exists() ||
                        targetFile.length() == 0L ||
                        (assetSize > 0 && targetFile.length() != assetSize)

                if (needsCopy) {
                    val tempFile = File(appContext.filesDir, "$DB_NAME.tmp")
                    appContext.assets.open(DB_NAME).use { input ->
                        FileOutputStream(tempFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                    if (targetFile.exists()) targetFile.delete()
                    tempFile.renameTo(targetFile)
                }

                db = SQLiteDatabase.openDatabase(
                    targetFile.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
                )
            }
        } catch (_: Throwable) {
            db = null
        } finally {
            isOpening = false
        }
    }

    fun isAvailable(): Boolean = db?.isOpen == true

    fun queryPrefixCompletions(prefix: String, limit: Int = 25): List<Pair<String, Double>> {
        val database = db ?: return emptyList()
        if (prefix.isBlank() || !database.isOpen) return emptyList()

        val upperBound = prefix.dropLast(1) + (prefix.last() + 1)
        val results = ArrayList<Pair<String, Double>>(limit)
        try {
            database.rawQuery(
                "SELECT word, freq FROM unigrams WHERE word >= ? AND word < ? ORDER BY freq DESC LIMIT ?",
                arrayOf(prefix, upperBound, limit.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    results.add(cursor.getString(0) to cursor.getDouble(1))
                }
            }
        } catch (_: Throwable) {
        }
        return results
    }

    fun queryCandidatePoolByLength(minLen: Int, maxLen: Int, limit: Int = 320): List<Pair<String, Double>> {
        val database = db ?: return emptyList()
        if (!database.isOpen) return emptyList()
        val results = ArrayList<Pair<String, Double>>(limit)
        try {
            database.rawQuery(
                "SELECT word, freq FROM unigrams WHERE len BETWEEN ? AND ? ORDER BY freq DESC LIMIT ?",
                arrayOf(minLen.toString(), maxLen.toString(), limit.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    results.add(cursor.getString(0) to cursor.getDouble(1))
                }
            }
        } catch (_: Throwable) {
        }
        return results
    }

    fun queryBigramNextWords(w1: String, limit: Int = 6): List<Pair<String, Double>> {
        val database = db ?: return emptyList()
        if (!database.isOpen) return emptyList()
        val results = ArrayList<Pair<String, Double>>(limit)
        try {
            database.rawQuery(
                "SELECT w2, freq FROM bigrams WHERE w1 = ? ORDER BY freq DESC LIMIT ?",
                arrayOf(w1, limit.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    results.add(cursor.getString(0) to cursor.getDouble(1))
                }
            }
        } catch (_: Throwable) {
        }
        return results
    }

    fun queryTrigramNextWords(w1: String, w2: String, limit: Int = 6): List<Pair<String, Double>> {
        val database = db ?: return emptyList()
        if (!database.isOpen) return emptyList()
        val results = ArrayList<Pair<String, Double>>(limit)
        try {
            database.rawQuery(
                "SELECT w3, freq FROM trigrams WHERE w1 = ? AND w2 = ? ORDER BY freq DESC LIMIT ?",
                arrayOf(w1, w2, limit.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    results.add(cursor.getString(0) to cursor.getDouble(1))
                }
            }
        } catch (_: Throwable) {
        }
        return results
    }

    fun close() {
        try {
            db?.close()
        } catch (_: Throwable) {
        } finally {
            db = null
        }
    }

    companion object {
        private const val DB_NAME = "language_model.db"
    }
}