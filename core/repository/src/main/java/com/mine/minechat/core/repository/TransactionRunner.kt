package com.mine.minechat.core.repository

import androidx.room.withTransaction
import com.mine.minechat.core.database.db.MineChatDatabase

/**
 * 事务边界 —— `RoomDatabase.withTransaction` 的**注入缝**。
 *
 * 为什么值得抽这一层：本模块的单测全部跑在**纯 JVM**（无 Android / 无 Room），而仓储里最需要测试的
 * 恰恰是事务体本身 —— `insertSummary` / `unfoldSummary` 是「两条 SQL 组成的原子动作」，
 * 顺序写反（先删行后改挂）就会顺着 `parent_id` 自引用把**折叠点之后的整段对话**级联删掉。
 *
 * 把 `withTransaction` 挡在一个函数接口后面，单测就能用 `TransactionRunner { it() }` 驱动**真实的仓储实现**，
 * 而不是在测试里再抄一份等价逻辑 —— 抄一份 = 自己跟自己比，什么也锁不住（`StorageStatsAggTest` 里
 * 「假绿比红更危险」说的是同一件事）。
 *
 * 生产装配点（`RepositoryModule`）**不感知本接口**：`MessageRepositoryImpl` 用默认参数自建
 * [RoomTransactionRunner]，行为与抽取前逐字相同。
 */
interface TransactionRunner {
    suspend fun <R> run(block: suspend () -> R): R
}

/** 生产实现：走 Room 的真事务（`beginTransaction` / `setTransactionSuccessful` / `endTransaction`）。 */
class RoomTransactionRunner(private val db: MineChatDatabase) : TransactionRunner {
    override suspend fun <R> run(block: suspend () -> R): R = db.withTransaction { block() }
}