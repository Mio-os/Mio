package com.mine.minechat.core.memory.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.mine.minechat.core.memory.dao.MemoryFileDao
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.dao.MemoryRunDao
import com.mine.minechat.core.memory.entity.MemoryFileEntity
import com.mine.minechat.core.memory.entity.MemoryProgressEntity
import com.mine.minechat.core.memory.entity.MemoryRunEntity

// 记忆独立桶 memory.db：memory_file / memory_progress / memory_runs 三表，destructive 清库重建（预览期口径）。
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
