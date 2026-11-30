package com.mine.mio.core.database.di

import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.database.db.FlowExecutionDatabase
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.database.db.VideoDatabase
import kotlinx.coroutines.Dispatchers
import org.koin.core.module.Module
import org.koin.core.scope.Scope
import org.koin.dsl.module

// 跨平台 Room 数据库 + DAO 装配核心（Android / Windows / Linux 共用）。
// schema 变更走 bump version + 清库重建，不写迁移；usage.db 独立落盘防主库清库丢历史账本。
fun databaseCoreModule(
    videoBuilder: Scope.() -> RoomDatabase.Builder<VideoDatabase>,
    flowExecutionBuilder: Scope.() -> RoomDatabase.Builder<FlowExecutionDatabase>,
    mioBuilder: Scope.() -> RoomDatabase.Builder<MioDatabase>,
    usageBuilder: Scope.() -> RoomDatabase.Builder<UsageDatabase>,
    driver: SQLiteDriver = BundledSQLiteDriver(),
    onOpenLog: ((SQLiteConnection) -> Unit)? = null,
    onDestructiveLog: ((SQLiteConnection) -> Unit)? = null,
): Module = module {
    single {
        usageBuilder()
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
    }
    single { get<UsageDatabase>().usageLedgerDao() }
    single {
        videoBuilder()
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
    }
    single { get<VideoDatabase>().tasks() }
    single {
        flowExecutionBuilder()
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
    }
    single {
        mioBuilder()
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .fallbackToDestructiveMigration(dropAllTables = true)
            .addCallback(object : RoomDatabase.Callback() {
                override fun onDestructiveMigration(connection: SQLiteConnection) {
                    onDestructiveLog?.invoke(connection)
                }

                override fun onOpen(connection: SQLiteConnection) {
                    onOpenLog?.invoke(connection)
                }
            })
            .build()
    }
    single { get<MioDatabase>().providerDao() }
    single { get<MioDatabase>().modelDao() }
    single { get<MioDatabase>().assistantDao() }
    single { get<MioDatabase>().sessionDao() }
    single { get<MioDatabase>().agentConfigDao() }
    single { get<MioDatabase>().flowDao() }
    single { get<MioDatabase>().runTerminalDao() }
    single { get<MioDatabase>().messageDao() }
    single { get<MioDatabase>().messagePartDao() }
    single { get<MioDatabase>().mcpServerDao() }
    single { get<MioDatabase>().presetDao() }
    single { get<MioDatabase>().worldBookDao() }
    single { get<MioDatabase>().regexScriptDao() }
    single { get<MioDatabase>().regexGroupDao() }
    single { get<MioDatabase>().automationTaskDao() }
    single { get<MioDatabase>().automationRunDao() }
    single { get<MioDatabase>().automationRoundCursorDao() }
}
