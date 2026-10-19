package com.mine.minechat.core.memory.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.mine.minechat.core.memory.dao.MemoryFileDao
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.dao.MemorySceneDao
import com.mine.minechat.core.memory.entity.MemoryFileEntity
import com.mine.minechat.core.memory.entity.MemoryProgressEntity
import com.mine.minechat.core.memory.entity.MemorySceneEntity

/**
 * 记忆独立桶 `memory.db`（方案 D2，与主库 minechat.db / 知识桶 knowledge.db 平级隔离）：
 * 三表 = `memory_file`（GLOBAL 文件库）/ `memory_scene`（SESSION 状态卡版本链）/ `memory_progress`（整理进度）。
 * **允许 destructive 重建**（预览期口径，与 knowledge.db 同款：bump = 记忆清零、事前预告）；
 * 记忆 = 聊天蒸馏的派生数据但重建成本高（重蒸馏要模型调用），故独立桶防主库频繁清库陪葬。
 */
@Database(
    entities = [
        MemoryFileEntity::class,
        MemorySceneEntity::class,
        MemoryProgressEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class MemoryDatabase : RoomDatabase() {
    abstract fun memoryFileDao(): MemoryFileDao
    abstract fun memorySceneDao(): MemorySceneDao
    abstract fun memoryProgressDao(): MemoryProgressDao
}
