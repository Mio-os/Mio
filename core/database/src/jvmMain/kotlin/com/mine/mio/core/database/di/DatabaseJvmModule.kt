package com.mine.mio.core.database.di

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.RuntimeLogDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.database.db.standardPragmaCallback
import kotlinx.coroutines.Dispatchers
import org.koin.core.module.Module
import java.io.File

// 桌面 / 服务器纯 JVM 数据库装配：按指定目录落盘，使用 BundledSQLiteDriver（Windows / Linux 开箱直跑）。
fun databaseJvmModule(databasesDir: File): Module = databaseCoreModule(
    runtimeLogBuilder = {
        databasesDir.mkdirs()
        Room.databaseBuilder<RuntimeLogDatabase>(name = File(databasesDir, "runtime.db").absolutePath)
    },
    mioBuilder = {
        databasesDir.mkdirs()
        Room.databaseBuilder<MioDatabase>(name = File(databasesDir, "mio.db").absolutePath)
            .addMigrations(MioDatabase.MIGRATION_1_2)
    },
    usageBuilder = {
        databasesDir.mkdirs()
        Room.databaseBuilder<UsageDatabase>(name = File(databasesDir, "usage.db").absolutePath)
    },
)

// 纯 JVM 内存主库便捷工厂（供无头单测使用，无需 Robolectric）。
fun inMemoryMioDatabase(): MioDatabase =
    Room.inMemoryDatabaseBuilder<MioDatabase>()
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addMigrations(MioDatabase.MIGRATION_1_2)
        .addCallback(standardPragmaCallback())
        .build()

// 纯 JVM 内存运行日志库便捷工厂（供无头单测使用）。
fun inMemoryRuntimeLogDatabase(): RuntimeLogDatabase =
    Room.inMemoryDatabaseBuilder<RuntimeLogDatabase>()
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addCallback(standardPragmaCallback())
        .build()

// 纯 JVM 内存用量账本便捷工厂（供无头单测使用）。
fun inMemoryUsageDatabase(): UsageDatabase =
    Room.inMemoryDatabaseBuilder<UsageDatabase>()
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addCallback(standardPragmaCallback())
        .build()
