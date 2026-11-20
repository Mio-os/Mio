package com.mine.minechat.core.memory.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.mine.minechat.core.memory.dao.MemoryFileDao
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.dao.MemoryRunDao
import com.mine.minechat.core.memory.entity.MemoryFileEntity
import com.mine.minechat.core.memory.entity.MemoryProgressEntity
import com.mine.minechat.core.memory.entity.MemoryRunEntity

// 记忆独立桶 memory.db：文件、会话进度、运行摘要和逐条变更四张表，destructive 清库重建（预览期口径）。
@Database(
    entities = [
        MemoryFileEntity::class,
        MemoryProgressEntity::class,
        MemoryRunEntity::class,
        com.mine.minechat.core.memory.entity.MemoryChangeEntity::class,
    ],
    version = 7,
    exportSchema = false,
)
abstract class MemoryDatabase : RoomDatabase() {
    abstract fun memoryChangeDao(): com.mine.minechat.core.memory.dao.MemoryChangeDao
    abstract fun memoryFileDao(): MemoryFileDao
    abstract fun memoryProgressDao(): MemoryProgressDao
    abstract fun memoryRunDao(): MemoryRunDao
}
