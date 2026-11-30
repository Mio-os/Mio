package com.mine.mio.core.database.di

import android.util.Log
import androidx.room.Room
import androidx.sqlite.SQLiteConnection
import com.mine.mio.core.database.db.FlowExecutionDatabase
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.database.db.VideoDatabase
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module

// Android 端数据库装配：打开原 getDatabasePath 路径（零存量数据破坏），统一使用 BundledSQLiteDriver。
val databaseModule: Module = databaseCoreModule(
    videoBuilder = {
        val ctx = androidContext().applicationContext
        Room.databaseBuilder<VideoDatabase>(ctx, ctx.getDatabasePath("video.db").absolutePath)
    },
    flowExecutionBuilder = {
        val ctx = androidContext().applicationContext
        Room.databaseBuilder<FlowExecutionDatabase>(ctx, ctx.getDatabasePath("flow-execution.db").absolutePath)
    },
    mioBuilder = {
        val ctx = androidContext().applicationContext
        Room.databaseBuilder<MioDatabase>(ctx, ctx.getDatabasePath("mio.db").absolutePath)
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
