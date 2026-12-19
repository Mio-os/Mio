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

// Mio 核心业务主数据库（mio.db）：v2（19 张统一业务表 + provider.protocol_config，与 Rust `mio-db` 100% 同构互通）。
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
    version = 2,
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

    companion object {
        // v1 -> v2 无损迁移：为 `provider` 表补齐 `protocol_config` 列（空串默认）。
        // 先查 `PRAGMA table_info` 避免崩溃重跑触发 duplicate column 错误，保证 100% 幂等。
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(connection: SQLiteConnection) {
                val hasProtocolConfig = connection.prepare("PRAGMA table_info(`provider`)").use { stmt ->
                    var found = false
                    while (stmt.step()) {
                        if (stmt.getText(1) == "protocol_config") {
                            found = true
                            break
                        }
                    }
                    found
                }
                if (!hasProtocolConfig) {
                    connection.execSQL(
                        "ALTER TABLE `provider` ADD COLUMN `protocol_config` TEXT NOT NULL DEFAULT ''",
                    )
                }
            }
        }
    }
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object MioDatabaseConstructor : RoomDatabaseConstructor<MioDatabase> {
    override fun initialize(): MioDatabase
}
