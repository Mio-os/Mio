package com.mine.mio.core.knowledge.di

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.knowledge.search.KnowledgeFtsIndex
import kotlinx.coroutines.Dispatchers
import org.koin.core.module.Module
import java.io.File

// 桌面 / 服务器纯 JVM knowledge.db 装配（BundledSQLiteDriver + FTS4 + SQLite 精确向量扫描）。
fun knowledgeJvmModule(databasesDir: File, cacheDir: File): Module = knowledgeCoreModule(
    builder = {
        databasesDir.mkdirs()
        Room.databaseBuilder<KnowledgeDatabase>(name = File(databasesDir, "knowledge.db").absolutePath)
    },
    cacheDir = { cacheDir },
    databaseFile = { File(databasesDir, "knowledge.db") },
)

fun inMemoryKnowledgeDatabase(): KnowledgeDatabase =
    Room.inMemoryDatabaseBuilder<KnowledgeDatabase>()
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addCallback(KnowledgeFtsIndex.callback())
        .build()
