package com.ink.chat.data.room

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ink.chat.data.room.dao.ConversationDao
import com.ink.chat.data.room.dao.MessageDao
import com.ink.chat.data.room.dao.ModelCacheDao
import com.ink.chat.data.room.dao.StudyDao
import com.ink.chat.data.room.dao.UsageDao
import com.ink.chat.data.room.entity.ConversationEntity
import com.ink.chat.data.room.entity.MessageEntity
import com.ink.chat.data.room.entity.ModelCacheEntity
import com.ink.chat.data.room.entity.StudyQuestionEntity
import com.ink.chat.data.room.entity.StudyRecordEntity
import com.ink.chat.data.room.entity.UsageEntity

/**
 * ink-chat 数据库（§4.4 四表；M6.0 增加学习模式两表）。
 * 开发期使用 fallbackToDestructiveMigration（【心得·代码层 Room-3】）；
 * **首次发布起**换用正式 Migration，版本号每次结构变更 +1。
 */
@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        UsageEntity::class,
        ModelCacheEntity::class,
        StudyQuestionEntity::class,
        StudyRecordEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class InkDatabase : RoomDatabase() {

    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun usageDao(): UsageDao
    abstract fun modelCacheDao(): ModelCacheDao
    abstract fun studyDao(): StudyDao

    companion object {
        /** M5.6：usage_logs 增加缓存命中/未命中列（正式迁移，保数据；fallback 仍为开发兜底） */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE usage_logs ADD COLUMN cache_hit_tokens INTEGER")
                db.execSQL("ALTER TABLE usage_logs ADD COLUMN cache_miss_tokens INTEGER")
            }
        }

        /** M6.0：新增错题本两表（正式迁移，历史对话与设置不受影响） */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `study_questions` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`fingerprint` TEXT NOT NULL, " +
                        "`subject` TEXT NOT NULL, " +
                        "`stem` TEXT NOT NULL, " +
                        "`passage` TEXT, " +
                        "`options_json` TEXT NOT NULL, " +
                        "`answer` TEXT, " +
                        "`explanation` TEXT, " +
                        "`tags` TEXT, " +
                        "`difficulty` TEXT, " +
                        "`wrong_count` INTEGER NOT NULL, " +
                        "`last_wrong_at` INTEGER, " +
                        "`mastered` INTEGER NOT NULL, " +
                        "`source_conversation_id` INTEGER, " +
                        "`source_message_id` INTEGER, " +
                        "`created_at` INTEGER NOT NULL, " +
                        "`updated_at` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `idx_study_fingerprint` ON `study_questions` (`fingerprint`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_study_subject` ON `study_questions` (`subject`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_study_last_wrong` ON `study_questions` (`last_wrong_at`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `study_records` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`question_id` INTEGER NOT NULL, " +
                        "`chosen` TEXT, " +
                        "`correct` TEXT, " +
                        "`reason` TEXT, " +
                        "`note` TEXT, " +
                        "`created_at` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_study_rec_time` ON `study_records` (`question_id`, `created_at`)")
            }
        }

        fun build(context: Context): InkDatabase =
            Room.databaseBuilder(context, InkDatabase::class.java, "ink_chat.db")
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4)
                .fallbackToDestructiveMigration()
                .build()
    }
}