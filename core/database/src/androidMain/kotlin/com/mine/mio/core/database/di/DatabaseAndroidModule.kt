package com.mine.mio.core.database.di

import android.util.Log
import androidx.room.Room
import androidx.sqlite.SQLiteConnection
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.RuntimeLogDatabase
import com.mine.mio.core.database.db.UsageDatabase
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module

// Android 端数据库装配：统一使用 BundledSQLiteDriver 与标准 PRAGMA。
val databaseModule: Module = databaseCoreModule(
    runtimeLogBuilder = {
        val ctx = androidContext().applicationContext
        Room.databaseBuilder<RuntimeLogDatabase>(ctx, ctx.getDatabasePath("runtime.db").absolutePath)
    },
    mioBuilder = {
        val ctx = androidContext().applicationContext
        Room.databaseBuilder<MioDatabase>(ctx, ctx.getDatabasePath("mio.db").absolutePath)
            .addMigrations(MioDatabase.MIGRATION_1_2)
    },
    usageBuilder = {
        val ctx = androidContext().applicationContext
        Room.databaseBuilder<UsageDatabase>(ctx, ctx.getDatabasePath("usage.db").absolutePath)
    },
    onOpenLog = { conn ->
        Log.i("MioDatabase", "主库已打开，版本=${readUserVersion(conn)}")
    },
    onDestructiveLog = { conn ->
        Log.i("MioDatabase", "重建旧主库，原版本=${readUserVersion(conn)}")
    },
)

private fun readUserVersion(connection: SQLiteConnection): Int = runCatching {
    connection.prepare("PRAGMA user_version").use { stmt ->
        if (stmt.step()) stmt.getInt(0) else -1
    }
}.getOrDefault(-1)
