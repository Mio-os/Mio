package com.mine.mio.core.database.db

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.mine.mio.core.database.dao.AutomationRunDao
import com.mine.mio.core.database.entity.AutomationRunEntity

// Beta 1 -> v2 正式迁移：退役旧流程图运行日志表（flow_event / flow_execution），保留 automation_run 全部记录。
val RUNTIME_MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("DROP TABLE IF EXISTS flow_event")
        connection.execSQL("DROP TABLE IF EXISTS flow_execution")
    }
}

// 运行轨迹独立桶（runtime.db）：v2（仅保留自动化运行记录，与核心业务主库解耦、自动裁剪、默认不进热备份）。
@Database(
    entities = [
        AutomationRunEntity::class,
    ],
    version = 2,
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
