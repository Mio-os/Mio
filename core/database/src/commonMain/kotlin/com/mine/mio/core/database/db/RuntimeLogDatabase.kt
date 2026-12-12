package com.mine.mio.core.database.db

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import com.mine.mio.core.database.dao.AutomationRunDao
import com.mine.mio.core.database.entity.AutomationRunEntity

// 运行轨迹独立桶（runtime.db）：全新干净 v1 基线（仅保留自动化运行记录，与核心业务主库解耦、自动裁剪、默认不进热备份）。
@Database(
    entities = [
        AutomationRunEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@ConstructedBy(RuntimeLogDatabaseConstructor::class)
abstract class RuntimeLogDatabase : RoomDatabase() {
    abstract fun automationRuns(): AutomationRunDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object RuntimeLogDatabaseConstructor : RoomDatabaseConstructor<RuntimeLogDatabase> {
    override fun initialize(): RuntimeLogDatabase
}
