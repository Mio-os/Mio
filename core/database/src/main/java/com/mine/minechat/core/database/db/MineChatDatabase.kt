package com.mine.minechat.core.database.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.mine.minechat.core.database.dao.AssistantDao
import com.mine.minechat.core.database.dao.AssistantRefDao
import com.mine.minechat.core.database.dao.McpServerDao
import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.dao.ModelDao
import com.mine.minechat.core.database.dao.PresetDao
import com.mine.minechat.core.database.dao.ProviderDao
import com.mine.minechat.core.database.dao.RegexGroupDao
import com.mine.minechat.core.database.dao.RegexScriptDao
import com.mine.minechat.core.database.dao.SessionDao
import com.mine.minechat.core.database.dao.WorldBookDao
import com.mine.minechat.core.database.entity.AssistantEntity
import com.mine.minechat.core.database.entity.AssistantRegexScriptEntity
import com.mine.minechat.core.database.entity.AssistantWorldBookEntity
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
import com.mine.minechat.core.database.entity.WorldBookEntity
import com.mine.minechat.core.database.entity.WorldBookEntryEntity

/**
 * MineChat 主数据库（Room）。
 *
 * 基础七表 `assistant / provider / model / session / message / message_part / mcp_server` 表达
 * 「多助手 → 每助手多会话 → 每会话多轮消息树 → 每轮多版本 + 多树叉」，外加 MCP 服务器配置；
 * 详见 `design/claude/architecture.md` §5.1（主库结构与迁移链权威）。
 *
 * ST 组装管线七表（见 `design/功能/ST组装管线/方案.md` §3）：`presets / preset_entries`（预设头+明细）、
 * `world_books / world_book_entries`（世界书头+明细）、`regex_scripts`（正则三来源同表）、
 * `assistant_world_book / assistant_regex_script`（助手↔全局项 多对多引用连接表）；
 * `regex_groups`（全局正则组，成员关系走 regex_scripts.group_id 列，删组仓库层事务级联）。
 *
 * 当前版本 **24**：v23→v24 为 `assistant.workenv_id`（工作环境软引用，见 `design/功能/workenv/方案.md`；
 * 本行此前陈旧记 22，随本次 bump 修正——版本唯一权威 = 下方 `version` 参数）；
 * 迁移链同包 `di/Migrations.kt`。
 */
@Database(
    entities = [
        AssistantEntity::class,
        ProviderEntity::class,
        ModelEntity::class,
        SessionEntity::class,
        MessageEntity::class,
        MessagePartEntity::class,
        McpServerEntity::class,
        PresetEntity::class,
        PresetEntryEntity::class,
        WorldBookEntity::class,
        WorldBookEntryEntity::class,
        RegexScriptEntity::class,
        RegexGroupEntity::class,
        AssistantWorldBookEntity::class,
        AssistantRegexScriptEntity::class,
    ],
    version = 24,
    exportSchema = true,
)
abstract class MineChatDatabase : RoomDatabase() {
    abstract fun assistantDao(): AssistantDao
    abstract fun providerDao(): ProviderDao
    abstract fun modelDao(): ModelDao
    abstract fun sessionDao(): SessionDao
    abstract fun messageDao(): MessageDao
    abstract fun messagePartDao(): MessagePartDao
    abstract fun mcpServerDao(): McpServerDao
    abstract fun presetDao(): PresetDao
    abstract fun worldBookDao(): WorldBookDao
    abstract fun regexScriptDao(): RegexScriptDao
    abstract fun regexGroupDao(): RegexGroupDao
    abstract fun assistantRefDao(): AssistantRefDao
}