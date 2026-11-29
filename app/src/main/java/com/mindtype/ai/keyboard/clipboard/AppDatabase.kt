package com.mindtype.ai.keyboard.clipboard

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mindtype.ai.keyboard.engine.db.UserBigramEntity
import com.mindtype.ai.keyboard.engine.db.UserLearningDao
import com.mindtype.ai.keyboard.engine.db.UserTrigramEntity
import com.mindtype.ai.keyboard.engine.db.UserWordEntity

@Database(
    entities = [
        ClipboardItem::class,
        UserWordEntity::class,
        UserBigramEntity::class,
        UserTrigramEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun clipboardDao(): ClipboardDao
    abstract fun userLearningDao(): UserLearningDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_clipboard_history_isPinned_timestamp` " +
                            "ON `clipboard_history` (`isPinned`, `timestamp`)"
                )
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "mindtype_clipboard_db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}