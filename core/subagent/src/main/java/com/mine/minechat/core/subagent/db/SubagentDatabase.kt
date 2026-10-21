package com.mine.minechat.core.subagent.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.mine.minechat.core.subagent.dao.SubagentMessageDao
import com.mine.minechat.core.subagent.dao.SubagentSessionDao
import com.mine.minechat.core.subagent.entity.SubagentMessageEntity
import com.mine.minechat.core.subagent.entity.SubagentSessionEntity

/**
 * 子代理会话独立桶 `subagent.db`（与主库 minechat.db / knowledge.db / memory.db 平级隔离）：
 * 两表 = `subagent_sessions`（会话头）/ `subagent_messages`（真·对话日志）。
 * **允许 destructive 重建**（预览期口径，与 knowledge.db 同款：bump = 子代理历史清零、事前预告）；
 * 子代理 transcript 是引擎自产的过程数据（规模大、可独立清理、用户不直接编辑），故独立桶不背主库。
 */
@Database(
    entities = [SubagentSessionEntity::class, SubagentMessageEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class SubagentDatabase : RoomDatabase() {
    abstract fun subagentSessionDao(): SubagentSessionDao
    abstract fun subagentMessageDao(): SubagentMessageDao
}
