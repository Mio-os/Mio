package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import kotlinx.coroutines.flow.Flow

/**
 * 记忆仓库接口（3 级 × 2 栏四元组：级 = 隔离字段 / 栏 = 对象分工 / 名 = 显示标题 / content = 全文）。
 *
 * 文件定位 = scope + [MemoryCategory] + name（同一级同一栏内名字唯一，重名 = 同一文件）。
 * 写操作带 `ifVersion` 做乐观锁（版本 = 内容 SHA-256 前 12 hex）：
 * `"new"` 新建 / 传版本号基于该版本修改 / `null` 不校验（用户在界面直接编辑）。
 * 内容层操作（content 全文）供模型工具与整理器用；字段层 [updateFileFields] 供 UI 编辑页用
 * （frontmatter 拼装住实现层，feature 不碰 markdown 格式）。
 */
interface MemoryRepository {

    // ---- 文件库（三级：GLOBAL / ASSISTANT / SESSION；栏：PROFILE / COMPREHENSIVE）----

    fun filesFlow(scope: MemoryScope): Flow<List<MemoryFile>>

    suspend fun getFiles(scope: MemoryScope): List<MemoryFile>

    suspend fun getFile(scope: MemoryScope, category: MemoryCategory, name: String): MemoryFile?

    /** 新建或整体覆盖（content = 完整 markdown，含 frontmatter）。 */
    suspend fun writeFile(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        content: String,
        ifVersion: String?,
    ): MemoryWriteResult

    /** 唯一匹配替换（oldStr 匹配 0 或多处即 Rejected）；newStr 空 = 删整行连换行。 */
    suspend fun replaceInFile(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        oldStr: String,
        newStr: String,
        ifVersion: String?,
    ): MemoryWriteResult

    suspend fun appendToFile(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        line: String,
        ifVersion: String?,
    ): MemoryWriteResult

    suspend fun deleteFile(scope: MemoryScope, category: MemoryCategory, name: String, ifVersion: String?): MemoryWriteResult

    /**
     * UI 编辑页保存：分字段直写（免版本校验；frontmatter 由实现层拼装）。
     * [newName] 与文件当前名不同 = 重命名（锁内一次完成写新删旧；目标名已存在返回 Rejected）。
     */
    suspend fun updateFileFields(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        newName: String,
        description: String,
        aliases: List<String>,
        body: String,
    ): MemoryWriteResult

    /** 清空整个域（UI 危险操作，须用户确认）。 */
    suspend fun deleteScopeFiles(scope: MemoryScope)

    // ---- 注入池（三级 × 两栏六宏）----

    /**
     * 常驻开关：该文件是否进对应「级 × 栏」的注入池。只改开关与池内顺序，
     * 不碰 content / updatedAt（版本号 = 内容哈希，故开关变化不影响乐观锁）。
     * [sortOrder] 仅在开启时生效（新开的项排到池尾由调用方算好）。
     */
    suspend fun setPinned(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        pinned: Boolean,
        sortOrder: Int = 0,
    )

    /** 池内注入顺序写回（拖拽结束一次性全量重写，[orderedNames] 下标即新 sortOrder）。 */
    suspend fun reorderPinned(scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>)

    // ---- 会话级清理 ----

    /** 会话记忆清理：删 SESSION 域全部文件 + 进度行（会话删除联动）。 */
    suspend fun deleteSessionMemory(sessionId: String)

    /** GLOBAL 域进度按消息 id 清（会话删除联动，分批调用；悬挂行无害、此为卫生清理）。 */
    suspend fun deleteGlobalProgressByMessages(messageIds: List<String>)

    // ---- 沉淀历史（三域键各查各的，可清空）----

    /** 该域的沉淀 run 历史（倒序限量持久列表；含失败 run）。 */
    fun runsFlow(scope: MemoryScope): Flow<List<MemoryConsolidationRun>>

    /** 清空该域的沉淀历史（只清历史，不动记忆本体）。 */
    suspend fun clearRuns(scope: MemoryScope)
}
