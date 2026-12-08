package com.ink.chat.data.room

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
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
import com.ink.chat.util.CrashLogger
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ink-chat 数据库（§4.4 四表；M6.0 增加学习模式两表）。
 *
 * 迁移策略（0.9.4 加固）：
 * - 正式迁移链 **1 → 2 → 3 → 4** 全部显式声明；1→2 采取「幂等补齐」写法（早期开发版结构不全时也能补上）；
 * - `fallbackToDestructiveMigration()` 仅作为**未知版本**的最后兜底；
 * - 兜底之前先做 [preflightBackup]：把旧库整体备份成 `ink_chat.db.bak-<时间>` 并写入诊断日志，
 *   避免「升级后聊天记录凭空消失」这种静默数据丢失。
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

        private const val TAG = "InkDatabase"
        private const val DB_NAME = "ink_chat.db"

        /** 当前 schema 版本（与 @Database(version) 保持一致） */
        private const val CURRENT_VERSION = 4

        /**
         * 1 → 2：v1 是 M0/M1 的开发期结构（可能缺列）。
         * 采用「缺什么补什么」的幂等写法，保证后续 2→3、3→4 能顺利执行；
         * 已经存在的列不会被重复添加。
         */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureColumn(db, "conversations", "archived", "INTEGER NOT NULL DEFAULT 0")
                ensureColumn(db, "conversations", "pinned", "INTEGER NOT NULL DEFAULT 0")
                ensureColumn(db, "conversations", "title", "TEXT NOT NULL DEFAULT '新对话'")
                ensureColumn(db, "messages", "reasoning_content", "TEXT")
                ensureColumn(db, "messages", "attachments", "TEXT")
                ensureColumn(db, "messages", "status", "TEXT NOT NULL DEFAULT 'done'")
                ensureColumn(db, "messages", "error", "TEXT")
                ensureColumn(db, "messages", "prompt_tokens", "INTEGER")
                ensureColumn(db, "messages", "completion_tokens", "INTEGER")
                ensureColumn(db, "messages", "think_ms", "INTEGER")
                ensureColumn(db, "usage_logs", "conversation_id", "INTEGER")
                ensureColumn(db, "usage_logs", "model", "TEXT")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `idx_msg_conv_time` ON `messages` (`conversation_id`, `created_at`)"
                )
            }
        }

        /** 2 → 3：usage_logs 增加缓存命中/未命中列（正式迁移，保数据） */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureColumn(db, "usage_logs", "cache_hit_tokens", "INTEGER")
                ensureColumn(db, "usage_logs", "cache_miss_tokens", "INTEGER")
            }
        }

        /** 3 → 4：新增错题本两表（正式迁移，历史对话与设置不受影响） */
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

        fun build(context: Context): InkDatabase {
            preflightBackup(context)
            return Room.databaseBuilder(context, InkDatabase::class.java, DB_NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .fallbackToDestructiveMigration()
                .build()
        }

        /** 列不存在才添加（幂等；ALTER TABLE ADD COLUMN 无法回滚，因此必须判重） */
        private fun ensureColumn(db: SupportSQLiteDatabase, table: String, column: String, spec: String) {
            if (columnsOf(db, table).contains(column)) return
            runCatching { db.execSQL("ALTER TABLE `$table` ADD COLUMN `$column` $spec") }
        }

        private fun columnsOf(db: SupportSQLiteDatabase, table: String): Set<String> {
            val out = mutableSetOf<String>()
            runCatching {
                db.query("PRAGMA table_info(`$table`)").use { c ->
                    val nameIdx = c.getColumnIndex("name")
                    while (c.moveToNext()) {
                        if (nameIdx >= 0) out += c.getString(nameIdx)
                    }
                }
            }
            return out
        }

        /**
         * 打开前预检：数据库版本不在 1..[CURRENT_VERSION] 时，先整体备份旧库再交给 Room
         * （Room 的破坏性迁移会清库；备份保证「至少还能找回」）。
         */
        private fun preflightBackup(context: Context) {
            runCatching {
                val file = context.getDatabasePath(DB_NAME)
                if (!file.exists() || file.length() == 0L) return
                val version = try {
                    SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version }
                } catch (t: Throwable) {
                    -1 // 打不开（损坏）：同样先备份，避免被重建覆盖
                }
                if (version in 1..CURRENT_VERSION) return

                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                var copied = 0
                listOf("", "-wal", "-shm").forEach { suffix ->
                    val src = File(file.path + suffix)
                    if (!src.isFile) return@forEach
                    val dst = File(file.path + ".bak-" + stamp + suffix)
                    runCatching {
                        src.copyTo(dst, overwrite = true)
                        copied++
                    }
                }
                val msg = "数据库版本异常（user_version=" + version + "，当前=" + CURRENT_VERSION +
                    "），已备份 " + copied + " 个文件为 " + DB_NAME + ".bak-" + stamp + "*，随后将重建。"
                Log.e(TAG, msg)
                (context.applicationContext as? android.app.Application)?.let {
                    CrashLogger.recordNote(it, "数据库预检", msg)
                }
            }.onFailure { Log.e(TAG, "预检失败（忽略，继续启动）", it) }
        }
    }
}
