package com.mine.mio.core.database.db

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import com.mine.mio.core.database.dao.RunTerminalDao
import com.mine.mio.core.database.entity.RunTerminalEntity
import com.mine.mio.core.database.dao.AutomationRoundCursorDao
import com.mine.mio.core.database.dao.AutomationRunDao
import com.mine.mio.core.database.dao.AutomationTaskDao
import com.mine.mio.core.database.dao.AssistantDao
import com.mine.mio.core.database.dao.McpServerDao
import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.dao.ModelDao
import com.mine.mio.core.database.dao.PresetDao
import com.mine.mio.core.database.dao.ProviderDao
import com.mine.mio.core.database.dao.RegexGroupDao
import com.mine.mio.core.database.dao.RegexScriptDao
import com.mine.mio.core.database.dao.SessionDao
import com.mine.mio.core.database.dao.AgentConfigDao
import com.mine.mio.core.database.dao.FlowDao
import com.mine.mio.core.database.dao.WorldBookDao
import com.mine.mio.core.database.entity.AutomationRoundCursorEntity
import com.mine.mio.core.database.entity.AutomationRunEntity
import com.mine.mio.core.database.entity.AutomationTaskEntity
import com.mine.mio.core.database.entity.AssistantEntity
import com.mine.mio.core.database.entity.FlowEntity
import com.mine.mio.core.database.entity.McpServerEntity
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.database.entity.MessagePartEntity
import com.mine.mio.core.database.entity.ModelEntity
import com.mine.mio.core.database.entity.PresetEntity
import com.mine.mio.core.database.entity.PresetEntryEntity
import com.mine.mio.core.database.entity.ProviderEntity
import com.mine.mio.core.database.entity.RegexGroupEntity
import com.mine.mio.core.database.entity.RegexScriptEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.database.entity.AgentConfigEntity
import com.mine.mio.core.database.entity.WorldBookEntity
import com.mine.mio.core.database.entity.WorldBookEntryEntity

// Mio 主数据库（Room）：Beta 1 基线 v1，schema 导出留档，后续升级一律写正式迁移。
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
        WorldBookEntity::class,
        WorldBookEntryEntity::class,
        RegexScriptEntity::class,
        RegexGroupEntity::class,
        FlowEntity::class,
        AutomationTaskEntity::class,
        AutomationRunEntity::class,
        AutomationRoundCursorEntity::class,
        RunTerminalEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@ConstructedBy(MioDatabaseConstructor::class)
abstract class MioDatabase : RoomDatabase() {
    abstract fun assistantDao(): AssistantDao
    abstract fun providerDao(): ProviderDao
    abstract fun modelDao(): ModelDao
    abstract fun sessionDao(): SessionDao
    abstract fun agentConfigDao(): AgentConfigDao
    abstract fun flowDao(): FlowDao
    abstract fun runTerminalDao(): RunTerminalDao
    abstract fun messageDao(): MessageDao
    abstract fun messagePartDao(): MessagePartDao
    abstract fun mcpServerDao(): McpServerDao
    abstract fun presetDao(): PresetDao
    abstract fun worldBookDao(): WorldBookDao
    abstract fun regexScriptDao(): RegexScriptDao
    abstract fun regexGroupDao(): RegexGroupDao
    abstract fun automationTaskDao(): AutomationTaskDao
    abstract fun automationRunDao(): AutomationRunDao
    abstract fun automationRoundCursorDao(): AutomationRoundCursorDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object MioDatabaseConstructor : RoomDatabaseConstructor<MioDatabase> {
    override fun initialize(): MioDatabase
}
