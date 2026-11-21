package com.mine.minechat.core.repository

import androidx.room.withTransaction
import com.mine.minechat.core.database.db.MineChatDatabase

// 事务边界注入缝：纯 JVM 单测用直通实现驱动真实仓储逻辑，生产走 RoomTransactionRunner
interface TransactionRunner {
    suspend fun <R> run(block: suspend () -> R): R
}

// 生产实现：走 Room 的真事务
class RoomTransactionRunner(private val db: MineChatDatabase) : TransactionRunner {
    override suspend fun <R> run(block: suspend () -> R): R = db.withTransaction { block() }
}