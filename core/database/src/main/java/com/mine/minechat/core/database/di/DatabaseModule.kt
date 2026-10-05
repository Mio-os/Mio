package com.mine.minechat.core.database.di

import androidx.room.Room
import com.mine.minechat.core.database.db.MineChatDatabase
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// Room 数据库 + 12 DAO 单例。
// 迁移链（MIGRATION_* / MIGRATIONS）2026-09-29 已拆出至同包 `Migrations.kt` —— 本文件曾超 300 行硬门，
// 且迁移对象本就自成一类；迁移规矩与各条迁移的口径注释随迁，见该文件头注。

val databaseModule = module {
    single {
        Room.databaseBuilder(androidContext(), MineChatDatabase::class.java, "minechat.db")
            .addMigrations(*MIGRATIONS)
            .build()
    }
    single { get<MineChatDatabase>().providerDao() }
    single { get<MineChatDatabase>().modelDao() }
    single { get<MineChatDatabase>().assistantDao() }
    single { get<MineChatDatabase>().sessionDao() }
    single { get<MineChatDatabase>().messageDao() }
    single { get<MineChatDatabase>().messagePartDao() }
    single { get<MineChatDatabase>().mcpServerDao() }
    single { get<MineChatDatabase>().presetDao() }
    single { get<MineChatDatabase>().worldBookDao() }
    single { get<MineChatDatabase>().regexScriptDao() }
    single { get<MineChatDatabase>().regexGroupDao() }
    single { get<MineChatDatabase>().assistantRefDao() }
}