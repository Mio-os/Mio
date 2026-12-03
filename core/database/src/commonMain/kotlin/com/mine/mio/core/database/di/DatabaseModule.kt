package com.mine.mio.core.database.di

import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.database.db.MIO_MIGRATION_1_2
import com.mine.mio.core.database.db.MIO_MIGRATION_2_3
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.RUNTIME_MIGRATION_1_2
import com.mine.mio.core.database.db.RuntimeLogDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.database.db.standardPragmaCallback
import kotlinx.coroutines.Dispatchers
import org.koin.core.module.Module
import org.koin.core.scope.Scope
import org.koin.dsl.module

// 跨平台 Room 数据库 + DAO 装配核心（Android / Windows / Linux 共用）。
// 三库职责：mio.db（核心业务真相 + 视频任务 + 服务端配置）、runtime.db（流程与自动化运行日志，自动裁剪不备份）、
// usage.db（永久无外键用量账本）；全库启用统一 PRAGMA（foreign_keys / WAL / synchronous=NORMAL / busy_timeout）。
fun databaseCoreModule(
    runtimeLogBuilder: Scope.() -> RoomDatabase.Builder<RuntimeLogDatabase>,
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
            .addCallback(standardPragmaCallback())
            .build()
    }
    single { get<UsageDatabase>().usageLedgerDao() }
    single {
        runtimeLogBuilder()
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(RUNTIME_MIGRATION_1_2)
            .addCallback(standardPragmaCallback())
            .build()
    }
    single { get<RuntimeLogDatabase>().automationRuns() }
    single {
        mioBuilder()
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(MIO_MIGRATION_1_2, MIO_MIGRATION_2_3)
            .addCallback(standardPragmaCallback(onOpenLog = onOpenLog, onDestructiveLog = onDestructiveLog))
            .build()
    }
    single { get<MioDatabase>().providerDao() }
    single { get<MioDatabase>().modelDao() }
    single { get<MioDatabase>().assistantDao() }
    single { get<MioDatabase>().sessionDao() }
    single { get<MioDatabase>().agentConfigDao() }
    single { get<MioDatabase>().runTerminalDao() }
    single { get<MioDatabase>().messageDao() }
    single { get<MioDatabase>().messagePartDao() }
    single { get<MioDatabase>().mcpServerDao() }
    single { get<MioDatabase>().presetDao() }
    single { get<MioDatabase>().regexScriptDao() }
    single { get<MioDatabase>().regexGroupDao() }
    single { get<MioDatabase>().automationTaskDao() }
    single { get<MioDatabase>().automationRoundCursorDao() }
    single { get<MioDatabase>().videoDao() }
    single { get<MioDatabase>().sessionPermissionDao() }
    single { get<MioDatabase>().mediaProfileDao() }
    single { get<MioDatabase>().serverSettingDao() }
}
