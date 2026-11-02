package com.mine.minechat.core.database.di

import androidx.room.Room
import com.mine.minechat.core.database.db.MineChatDatabase
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// Room 数据库 + 14 DAO 单例（#65 M0 增 flowDao——漏注册 = Koin 运行时才炸：RunModeViewModel → FlowRepository → FlowDao 无定义即崩，真机实证 2026-11-02）。
// ★ 预览期口径：schema 变更 = bump `MineChatDatabase.version` + 清库重建，**不写迁移**——迁移链
// （原 Migrations.kt / MigrationsLegacy.kt / 三个迁移测试）已整体退役，本文件不再有 addMigrations。
// 详版（含 bump 必做、代价与转正式版前置）→ design/claude/architecture.md §5.1 末。

val databaseModule = module {
    single {
        Room.databaseBuilder(androidContext(), MineChatDatabase::class.java, "minechat.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }
    single { get<MineChatDatabase>().providerDao() }
    single { get<MineChatDatabase>().modelDao() }
    single { get<MineChatDatabase>().assistantDao() }
    single { get<MineChatDatabase>().sessionDao() }
    single { get<MineChatDatabase>().configSnapshotDao() }
    single { get<MineChatDatabase>().flowDao() }
    single { get<MineChatDatabase>().messageDao() }
    single { get<MineChatDatabase>().messagePartDao() }
    single { get<MineChatDatabase>().mcpServerDao() }
    single { get<MineChatDatabase>().presetDao() }
    single { get<MineChatDatabase>().worldBookDao() }
    single { get<MineChatDatabase>().regexScriptDao() }
    single { get<MineChatDatabase>().regexGroupDao() }
    single { get<MineChatDatabase>().assistantRefDao() }
}