package com.mine.mio.core.memory.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.mine.mio.core.memory.dao.MemoryFileDao
import com.mine.mio.core.memory.dao.MemoryRunDao
import com.mine.mio.core.memory.entity.MemoryFileEntity
import com.mine.mio.core.memory.entity.MemoryProgressEntity
import com.mine.mio.core.memory.entity.MemoryRunEntity

// 记忆独立桶 memory.db：文件、事务回执、运行摘要和逐条变更四张表，destructive 清库重建（预览期口径）。
@Database(
    entities = [
        MemoryFileEntity::class,
        MemoryProgressEntity::class,
        MemoryRunEntity::class,
        com.mine.mio.core.memory.entity.MemoryChangeEntity::class,
    ],
    version = 7,
    exportSchema = false,
)
abstract class MemoryDatabase : RoomDatabase() {
    abstract fun memoryChangeDao(): com.mine.mio.core.memory.dao.MemoryChangeDao
    abstract fun memoryFileDao(): MemoryFileDao
    abstract fun memoryRunDao(): MemoryRunDao
}
