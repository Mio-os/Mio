package com.mine.mio.core.memory.di

import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.domain.memory.MemoryExtractionPort
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.memory.store.MemoryRepositoryImpl
import com.mine.mio.core.memory.tool.MemoryToolRuns
import kotlinx.coroutines.Dispatchers
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.core.scope.Scope
import org.koin.dsl.module

// 记忆模块跨平台装配核心（Android / Windows / Linux 共用）。
fun memoryCoreModule(
    builder: Scope.() -> RoomDatabase.Builder<MemoryDatabase>,
    driver: SQLiteDriver = BundledSQLiteDriver(),
): Module = module {
    single {
        builder()
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .addCallback(object : RoomDatabase.Callback() {
                override fun onOpen(connection: SQLiteConnection) {
                    connection.prepare("PRAGMA foreign_keys = ON").use { it.step() }
                    connection.prepare("PRAGMA journal_mode = WAL").use { it.step() }
                    connection.prepare("PRAGMA synchronous = NORMAL").use { it.step() }
                    connection.prepare("PRAGMA busy_timeout = 5000").use { it.step() }
                }
            })
            .build()
    }
    single { get<MemoryDatabase>().memoryFileDao() }
    single { get<MemoryDatabase>().memoryChangeDao() }
    single { MemoryRepositoryImpl(get(), get()) }
    single<MemoryRepository>(named("local_backend")) { get<MemoryRepositoryImpl>() }
    single<MemoryRepository> { get<MemoryRepositoryImpl>() }
    single {
        MemoryToolRuns(
            getOrNull(named("local_backend")) ?: get(),
            get(),
            get(),
            getOrNull(named("local_backend")) ?: get(),
        )
    }
    single<MemoryExtractionPort> { get<MemoryToolRuns>() }
}
