package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import kotlinx.coroutines.flow.Flow

// 记忆仓库：3 级 × 2 栏四元组文件库；写操作带 ifVersion 乐观锁，供模型工具与 UI 编辑页使用
interface MemoryRepository {

    // ---- 文件库 ----

    fun filesFlow(scope: MemoryScope): Flow<List<MemoryFile>>

    suspend fun getFiles(scope: MemoryScope): List<MemoryFile>

    suspend fun getFile(scope: MemoryScope, category: MemoryCategory, name: String): MemoryFile?

    // 新建或整体覆盖（content = 完整 markdown，含 frontmatter）
    suspend fun writeFile(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        content: String,
        ifVersion: String?,
    ): MemoryWriteResult

    // 唯一匹配替换（oldStr 匹配 0 或多处即 Rejected）；newStr 空 = 删整行连换行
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

    // UI 编辑页保存：分字段直写（免版本校验；frontmatter 由实现层拼装）；newName 不同 = 重命名
    suspend fun updateFileFields(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        newName: String,
        description: String,
        aliases: List<String>,
        body: String,
    ): MemoryWriteResult

    // 清空整个域（UI 危险操作，须用户确认）
    suspend fun deleteScopeFiles(scope: MemoryScope)

    // ---- 注入池 ----

    // 常驻开关：只管文件进不进注入池，不碰顺序/内容/版本（顺序 = 全列 sort_order，开关不动它）
    suspend fun setPinned(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        pinned: Boolean,
    )

    // 全列顺序写回（拖拽结束一次性重写 sort_order，常驻与否都参与排序）
    suspend fun reorder(scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>)

    // ---- 会话级清理 ----

    // 会话记忆清理：删 SESSION 域全部文件 + 进度行（会话删除联动）
    suspend fun deleteSessionMemory(sessionId: String)

    // GLOBAL 域进度按消息 id 清（会话删除联动）
    suspend fun deleteGlobalProgressByMessages(messageIds: List<String>)

    // ---- 沉淀历史 ----

    // 该域的沉淀 run 历史（倒序限量，含失败 run）
    fun changesFlow(scope: MemoryScope): Flow<List<com.mine.minechat.core.model.MemoryChange>> = kotlinx.coroutines.flow.flowOf(emptyList())

    fun runsFlow(scope: MemoryScope): Flow<List<MemoryConsolidationRun>>

    // 清空该域的沉淀历史（只清历史，不动记忆本体）
    suspend fun clearRuns(scope: MemoryScope)
}
