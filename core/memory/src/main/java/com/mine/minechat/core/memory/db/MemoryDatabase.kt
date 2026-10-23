package com.mine.minechat.core.memory.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.mine.minechat.core.memory.dao.MemoryFileDao
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.dao.MemoryRunDao
import com.mine.minechat.core.memory.entity.MemoryFileEntity
import com.mine.minechat.core.memory.entity.MemoryProgressEntity
import com.mine.minechat.core.memory.entity.MemoryRunEntity

/**
 * 记忆独立桶 `memory.db`（与主库 minechat.db / 知识桶 knowledge.db 平级隔离）：
 * 三表 = `memory_file`（四元组主键：级 + 栏 + 名 + 内容）/ `memory_progress`（整理进度）
 * / `memory_runs`（沉淀历史）。
 * **允许 destructive 重建**（预览期口径，与 knowledge.db 同款：bump = 记忆清零、事前预告）；
 * 记忆 = 聊天蒸馏的派生数据但重建成本高（重蒸馏要模型调用），故独立桶防主库频繁清库陪葬。
 * v3→v4（2026-10-20，用户拍板四元组）：memory_file 主键 path → (category, name)，栏升列 ⇒ 清库重建。
 * v4→v5（2026-10-21，任务代理 T2）：memory_runs 加 usage 两列（token 账本）⇒ 清库重建。
 * v5→v6（2026-10-23，记忆注入宏第 2 步）：memory_file 加 pinned / sort_order（常驻开关 + 池内顺序）
 * ⇒ 清库重建（用户已确认「全是测试性数据」）。
 */
@Database(
    entities = [
        MemoryFileEntity::class,
        MemoryProgressEntity::class,
        MemoryRunEntity::class,
    ],
    version = 6,
    exportSchema = false,
)
abstract class MemoryDatabase : RoomDatabase() {
    abstract fun memoryFileDao(): MemoryFileDao
    abstract fun memoryProgressDao(): MemoryProgressDao
    abstract fun memoryRunDao(): MemoryRunDao
}
