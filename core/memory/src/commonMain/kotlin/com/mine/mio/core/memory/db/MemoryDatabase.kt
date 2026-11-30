package com.mine.mio.core.memory.db

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import com.mine.mio.core.memory.dao.MemoryFileDao
import com.mine.mio.core.memory.dao.MemoryRunDao
import com.mine.mio.core.memory.entity.MemoryFileEntity
import com.mine.mio.core.memory.entity.MemoryProgressEntity
import com.mine.mio.core.memory.entity.MemoryRunEntity

// 记忆独立桶 memory.db：Beta 1 基线 v1，schema 导出留档，后续升级写正式迁移。
@Database(
    entities = [
        MemoryFileEntity::class,
        MemoryProgressEntity::class,
        MemoryRunEntity::class,
        com.mine.mio.core.memory.entity.MemoryChangeEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@ConstructedBy(MemoryDatabaseConstructor::class)
abstract class MemoryDatabase : RoomDatabase() {
    abstract fun memoryChangeDao(): com.mine.mio.core.memory.dao.MemoryChangeDao
    abstract fun memoryFileDao(): MemoryFileDao
    abstract fun memoryRunDao(): MemoryRunDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object MemoryDatabaseConstructor : RoomDatabaseConstructor<MemoryDatabase> {
    override fun initialize(): MemoryDatabase
}
