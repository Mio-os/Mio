package com.mine.mio.core.database.db

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.mine.mio.core.database.dao.AgentConfigDao
import com.mine.mio.core.database.dao.AssistantDao
import com.mine.mio.core.database.dao.AutomationRoundCursorDao
import com.mine.mio.core.database.dao.AutomationTaskDao
import com.mine.mio.core.database.dao.McpServerDao
import com.mine.mio.core.database.dao.MediaProfileDao
import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.dao.ModelDao
import com.mine.mio.core.database.dao.PresetDao
import com.mine.mio.core.database.dao.ProviderDao
import com.mine.mio.core.database.dao.RegexGroupDao
import com.mine.mio.core.database.dao.RegexScriptDao
import com.mine.mio.core.database.dao.RunTerminalDao
import com.mine.mio.core.database.dao.ServerSettingDao
import com.mine.mio.core.database.dao.SessionDao
import com.mine.mio.core.database.dao.SessionPermissionDao
import com.mine.mio.core.database.entity.AgentConfigEntity
import com.mine.mio.core.database.entity.AssistantEntity
import com.mine.mio.core.database.entity.AutomationRoundCursorEntity
import com.mine.mio.core.database.entity.AutomationTaskEntity
import com.mine.mio.core.database.entity.McpServerEntity
import com.mine.mio.core.database.entity.MediaProfileEntity
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.database.entity.MessagePartEntity
import com.mine.mio.core.database.entity.ModelEntity
import com.mine.mio.core.database.entity.PresetEntity
import com.mine.mio.core.database.entity.PresetEntryEntity
import com.mine.mio.core.database.entity.ProviderEntity
import com.mine.mio.core.database.entity.RegexGroupEntity
import com.mine.mio.core.database.entity.RegexScriptEntity
import com.mine.mio.core.database.entity.RunTerminalEntity
import com.mine.mio.core.database.entity.ServerSettingEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.database.entity.SessionPermissionEntity

// Beta 1 -> v2 正式迁移：退役旧流程图后安全删除 flow 表，其余全部业务表与数据 100% 保留。
val MIO_MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("DROP TABLE IF EXISTS flow")
    }
}

// v2 -> v3 正式迁移：彻底移除世界书表（world_book_entries / world_books），
// 并将 regex_scripts 精简为纯显示正则（剔除 preset_id、prompt_only、markdown_only、substitute_regex、run_on_edit），
// 其余聊天/助手/记忆/预设/模型/提供商/自动化等所有用户数据 100% 保留。
val MIO_MIGRATION_2_3: Migration = object : Migration(2, 3) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("DROP TABLE IF EXISTS world_book_entries")
        connection.execSQL("DROP TABLE IF EXISTS world_books")
        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `regex_scripts_new` (
                `id` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `group_id` TEXT,
                `sort_order` INTEGER NOT NULL,
                `find_regex` TEXT NOT NULL,
                `replace_string` TEXT NOT NULL,
                `trim_strings_json` TEXT NOT NULL,
                `placement_json` TEXT NOT NULL,
                `disabled` INTEGER NOT NULL,
                `min_depth` INTEGER,
                `max_depth` INTEGER,
                `created_at` INTEGER NOT NULL,
                `updated_at` INTEGER NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`group_id`) REFERENCES `regex_groups`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        connection.execSQL(
            """
            INSERT INTO `regex_scripts_new` (
                `id`, `name`, `group_id`, `sort_order`, `find_regex`, `replace_string`,
                `trim_strings_json`, `placement_json`, `disabled`, `min_depth`, `max_depth`,
                `created_at`, `updated_at`
            )
            SELECT
                `id`, `name`, `group_id`, `sort_order`, `find_regex`, `replace_string`,
                `trim_strings_json`, `placement_json`, `disabled`, `min_depth`, `max_depth`,
                `created_at`, `updated_at`
            FROM `regex_scripts`
            WHERE `preset_id` IS NULL AND NOT (`prompt_only` = 1 AND `markdown_only` = 0)
            """.trimIndent(),
        )
        connection.execSQL("DROP TABLE `regex_scripts`")
        connection.execSQL("ALTER TABLE `regex_scripts_new` RENAME TO `regex_scripts`")
        connection.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_regex_scripts_group_id_sort_order` ON `regex_scripts` (`group_id`, `sort_order`)",
        )
    }
}

// Mio 核心业务主数据库（mio.db）：v3（退役世界书并精简为纯显示正则，运行日志剥离至 runtime.db）。
@Database(
    entities = [
        AssistantEntity::class,
        ProviderEntity::class,
        ModelEntity::class,
        SessionEntity::class,
        AgentConfigEntity::class,
        MessageEntity::class,
        MessagePartEntity::class,
        McpServerEntity::class,
        PresetEntity::class,
        PresetEntryEntity::class,
        RegexScriptEntity::class,
        RegexGroupEntity::class,
        AutomationTaskEntity::class,
        AutomationRoundCursorEntity::class,
        RunTerminalEntity::class,
        VideoRow::class,
        SessionPermissionEntity::class,
        MediaProfileEntity::class,
        ServerSettingEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
@ConstructedBy(MioDatabaseConstructor::class)
abstract class MioDatabase : RoomDatabase() {
    abstract fun assistantDao(): AssistantDao
    abstract fun providerDao(): ProviderDao
    abstract fun modelDao(): ModelDao
    abstract fun sessionDao(): SessionDao
    abstract fun agentConfigDao(): AgentConfigDao
    abstract fun runTerminalDao(): RunTerminalDao
    abstract fun messageDao(): MessageDao
    abstract fun messagePartDao(): MessagePartDao
    abstract fun mcpServerDao(): McpServerDao
    abstract fun presetDao(): PresetDao
    abstract fun regexScriptDao(): RegexScriptDao
    abstract fun regexGroupDao(): RegexGroupDao
    abstract fun automationTaskDao(): AutomationTaskDao
    abstract fun automationRoundCursorDao(): AutomationRoundCursorDao
    abstract fun videoDao(): VideoDao
    abstract fun sessionPermissionDao(): SessionPermissionDao
    abstract fun mediaProfileDao(): MediaProfileDao
    abstract fun serverSettingDao(): ServerSettingDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object MioDatabaseConstructor : RoomDatabaseConstructor<MioDatabase> {
    override fun initialize(): MioDatabase
}
