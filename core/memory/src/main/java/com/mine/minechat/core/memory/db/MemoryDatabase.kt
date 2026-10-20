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
 * 三表 = `memory_file`（三级同构文件库）/ `memory_progress`（整理进度）/ `memory_runs`（沉淀历史）。
 * **允许 destructive 重建**（预览期口径，与 knowledge.db 同款：bump = 记忆清零、事前预告）；
 * 记忆 = 聊天蒸馏的派生数据但重建成本高（重蒸馏要模型调用），故独立桶防主库频繁清库陪葬。
 * v1→v2（2026-10-20）：加 memory_runs 表 ⇒ 清库重建。
 * v2→v3（2026-10-20，用户拍板 3 级×2 栏模型）：**删 memory_scene 表（现场卡概念整台退役）** ⇒ 清库重建。
 */
@Database(
    entities = [
        MemoryFileEntity::class,
        MemoryProgressEntity::class,
        MemoryRunEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class MemoryDatabase : RoomDatabase() {
    abstract fun memoryFileDao(): MemoryFileDao
    abstract fun memoryProgressDao(): MemoryProgressDao
    abstract fun memoryRunDao(): MemoryRunDao
}
