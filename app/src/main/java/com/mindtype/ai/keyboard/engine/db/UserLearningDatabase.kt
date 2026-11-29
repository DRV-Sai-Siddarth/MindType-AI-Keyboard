package com.mindtype.ai.keyboard.engine.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import com.mindtype.ai.keyboard.clipboard.AppDatabase

@Entity(tableName = "user_words")
data class UserWordEntity(
    @PrimaryKey val word: String,
    val frequency: Int
)

@Entity(
    tableName = "user_bigrams",
    primaryKeys = ["previousWord", "nextWord"],
    indices = [Index(value = ["previousWord", "frequency"])]
)
data class UserBigramEntity(
    val previousWord: String,
    val nextWord: String,
    val frequency: Int
)

@Entity(
    tableName = "user_trigrams",
    primaryKeys = ["firstWord", "secondWord", "nextWord"],
    indices = [Index(value = ["firstWord", "secondWord", "frequency"])]
)
data class UserTrigramEntity(
    val firstWord: String,
    val secondWord: String,
    val nextWord: String,
    val frequency: Int
)

@Dao
interface UserLearningDao {
    @Query("SELECT word, frequency FROM user_words WHERE word >= :prefix AND word < :upperBound ORDER BY frequency DESC, word ASC LIMIT :limit")
    suspend fun getCompletions(prefix: String, upperBound: String, limit: Int): List<UserWordEntity>

    @Query("SELECT previousWord, nextWord, frequency FROM user_bigrams WHERE previousWord = :previous ORDER BY frequency DESC, nextWord ASC LIMIT :limit")
    suspend fun getNextWords(previous: String, limit: Int): List<UserBigramEntity>

    @Query("SELECT firstWord, secondWord, nextWord, frequency FROM user_trigrams WHERE firstWord = :first AND secondWord = :second ORDER BY frequency DESC, nextWord ASC LIMIT :limit")
    suspend fun getNextWordsForContext(first: String, second: String, limit: Int): List<UserTrigramEntity>

    @Query("SELECT word, frequency FROM user_words ORDER BY frequency DESC LIMIT :limit")
    suspend fun getTopWords(limit: Int): List<UserWordEntity>

    @Query("SELECT previousWord, nextWord, frequency FROM user_bigrams ORDER BY frequency DESC LIMIT :limit")
    suspend fun getTopBigrams(limit: Int): List<UserBigramEntity>

    @Query("SELECT firstWord, secondWord, nextWord, frequency FROM user_trigrams ORDER BY frequency DESC LIMIT :limit")
    suspend fun getTopTrigrams(limit: Int): List<UserTrigramEntity>

    @Query("UPDATE user_words SET frequency = CASE WHEN frequency < 2147483647 THEN frequency + 1 ELSE frequency END WHERE word = :word")
    suspend fun incrementWord(word: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertWordIfMissing(word: UserWordEntity)

    @Query("UPDATE user_bigrams SET frequency = CASE WHEN frequency < 2147483647 THEN frequency + 1 ELSE frequency END WHERE previousWord = :previous AND nextWord = :next")
    suspend fun incrementBigram(previous: String, next: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertBigramIfMissing(bigram: UserBigramEntity)

    @Query("UPDATE user_trigrams SET frequency = CASE WHEN frequency < 2147483647 THEN frequency + 1 ELSE frequency END WHERE firstWord = :first AND secondWord = :second AND nextWord = :next")
    suspend fun incrementTrigram(first: String, second: String, next: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTrigramIfMissing(trigram: UserTrigramEntity)

    @Transaction
    suspend fun learn(firstWord: String?, previousWord: String?, typedWord: String) {
        if (incrementWord(typedWord) == 0) {
            insertWordIfMissing(UserWordEntity(typedWord, 1))
        }
        if (previousWord != null) {
            if (incrementBigram(previousWord, typedWord) == 0) {
                insertBigramIfMissing(UserBigramEntity(previousWord, typedWord, 1))
            }
            if (firstWord != null) {
                if (incrementTrigram(firstWord, previousWord, typedWord) == 0) {
                    insertTrigramIfMissing(UserTrigramEntity(firstWord, previousWord, typedWord, 1))
                }
            }
        }
    }

    @Transaction
    suspend fun pruneToBounds() {
        pruneWords(MAX_USER_WORDS)
        pruneBigrams(MAX_USER_BIGRAMS)
        pruneTrigrams(MAX_USER_TRIGRAMS)
    }

    @Query("DELETE FROM user_words WHERE word NOT IN (SELECT word FROM user_words ORDER BY frequency DESC, word ASC LIMIT :maxRows)")
    suspend fun pruneWords(maxRows: Int)

    @Query("DELETE FROM user_bigrams WHERE (previousWord, nextWord) NOT IN (SELECT previousWord, nextWord FROM user_bigrams ORDER BY frequency DESC, previousWord ASC, nextWord ASC LIMIT :maxRows)")
    suspend fun pruneBigrams(maxRows: Int)

    @Query("DELETE FROM user_trigrams WHERE (firstWord, secondWord, nextWord) NOT IN (SELECT firstWord, secondWord, nextWord FROM user_trigrams ORDER BY frequency DESC, firstWord ASC, secondWord ASC, nextWord ASC LIMIT :maxRows)")
    suspend fun pruneTrigrams(maxRows: Int)

    companion object {
        private const val MAX_USER_WORDS = 8_000
        private const val MAX_USER_BIGRAMS = 15_000
        private const val MAX_USER_TRIGRAMS = 15_000
    }
}

object UserLearningDatabase {
    fun getDao(context: Context): UserLearningDao =
        AppDatabase.getDatabase(context).userLearningDao()
}