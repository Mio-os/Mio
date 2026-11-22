package com.mine.minechat.core.database.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.mine.minechat.core.database.dao.RunTerminalDao
import com.mine.minechat.core.database.entity.RunTerminalEntity
import com.mine.minechat.core.database.dao.AutomationRoundCursorDao
import com.mine.minechat.core.database.dao.AutomationRunDao
import com.mine.minechat.core.database.dao.AutomationTaskDao
import com.mine.minechat.core.database.dao.AssistantDao
import com.mine.minechat.core.database.dao.McpServerDao
import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.dao.ModelDao
import com.mine.minechat.core.database.dao.PresetDao
import com.mine.minechat.core.database.dao.ProviderDao
import com.mine.minechat.core.database.dao.RegexGroupDao
import com.mine.minechat.core.database.dao.RegexScriptDao
import com.mine.minechat.core.database.dao.SessionDao
import com.mine.minechat.core.database.dao.AgentConfigDao
import com.mine.minechat.core.database.dao.FlowDao
import com.mine.minechat.core.database.dao.WorldBookDao
import com.mine.minechat.core.database.entity.AutomationRoundCursorEntity
import com.mine.minechat.core.database.entity.AutomationRunEntity
import com.mine.minechat.core.database.entity.AutomationTaskEntity
import com.mine.minechat.core.database.entity.AssistantEntity
import com.mine.minechat.core.database.entity.FlowEntity
import com.mine.minechat.core.database.entity.McpServerEntity
import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.database.entity.MessagePartEntity
import com.mine.minechat.core.database.entity.ModelEntity
import com.mine.minechat.core.database.entity.PresetEntity
import com.mine.minechat.core.database.entity.PresetEntryEntity
import com.mine.minechat.core.database.entity.ProviderEntity
import com.mine.minechat.core.database.entity.RegexGroupEntity
import com.mine.minechat.core.database.entity.RegexScriptEntity
import com.mine.minechat.core.database.entity.SessionEntity
import com.mine.minechat.core.database.entity.AgentConfigEntity
import com.mine.minechat.core.database.entity.WorldBookEntity
import com.mine.minechat.core.database.entity.WorldBookEntryEntity

// MineChat 主数据库（Room）：基础七表（助手/服务商/模型/会话/消息树/分片/MCP）+ ST 四件套七表 + 配置快照表 + 流程图表。
// 预览期口径：schema 变更 = bump 下方 version + 清库重建，不写迁移；结构权威见 design/claude/architecture.md §5.1。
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
    version = 61,
    // 无迁移链 ⇒ exportSchema 无消费方，显式关闭免得每次 bump 落一个零消费方 JSON。
    exportSchema = false,
)
abstract class MineChatDatabase : RoomDatabase() {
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
