package com.mindtype.ai.keyboard.clipboard

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ClipboardDao {
    @Query("SELECT * FROM clipboard_history ORDER BY isPinned DESC, timestamp DESC LIMIT 50")
    fun getAllItems(): Flow<List<ClipboardItem>>

    @Query("SELECT content FROM clipboard_history ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLastItemContent(): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItem(item: ClipboardItem)

    @Update
    suspend fun updateItem(item: ClipboardItem)

    @Delete
    suspend fun deleteItem(item: ClipboardItem)

    @Query("DELETE FROM clipboard_history WHERE isPinned = 0")
    suspend fun clearUnpinned()

    @Query(
        "DELETE FROM clipboard_history WHERE isPinned = 0 AND id NOT IN (" +
                "SELECT id FROM clipboard_history WHERE isPinned = 0 ORDER BY timestamp DESC LIMIT :maxUnpinned" +
                ")"
    )
    suspend fun trimUnpinned(maxUnpinned: Int = MAX_UNPINNED_ITEMS)

    @Transaction
    suspend fun insertAndTrim(item: ClipboardItem) {
        insertItem(item)
        trimUnpinned(MAX_UNPINNED_ITEMS)
    }

    companion object {
        const val MAX_UNPINNED_ITEMS = 40
    }
}