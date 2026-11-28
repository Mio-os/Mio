package com.mine.mio.core.memory.di

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.memory.db.MemoryDatabase
import kotlinx.coroutines.Dispatchers
import org.koin.core.module.Module
import java.io.File

// 桌面 / 服务器纯 JVM memory.db 装配。
fun memoryJvmModule(databasesDir: File): Module = memoryCoreModule(
    builder = {
        databasesDir.mkdirs()
        Room.databaseBuilder<MemoryDatabase>(name = File(databasesDir, "memory.db").absolutePath)
    },
)

fun inMemoryMemoryDatabase(): MemoryDatabase =
    Room.inMemoryDatabaseBuilder<MemoryDatabase>()
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .build()
