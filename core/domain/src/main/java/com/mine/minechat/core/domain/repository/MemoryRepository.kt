package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemorySceneCard
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import kotlinx.coroutines.flow.Flow

/**
 * 记忆仓库接口（方案 D2/D4/D6；实现在 core:memory，独立桶 memory.db）。
 *
 * 写操作带 `ifVersion` 做乐观锁（版本 = 内容 SHA-256 前 12 hex）：
 * `"new"` 新建 / 传版本号基于该版本修改 / `null` 不校验（用户在界面直接编辑）。
 * 内容层操作（content 全文）供模型工具与整理器用；字段层 [updateFileFields] 供 UI 编辑页用
 * （frontmatter 拼装住实现层，feature 不碰 markdown 格式）。
 */
interface MemoryRepository {

    // ---- 文件库（三域：GLOBAL / ASSISTANT / SESSION〔M3 后演进：会话域放行，与本会话同寿〕）----

    fun filesFlow(scope: MemoryScope): Flow<List<MemoryFile>>

    suspend fun getFiles(scope: MemoryScope): List<MemoryFile>

    suspend fun getFile(scope: MemoryScope, path: String): MemoryFile?

    /** 新建或整体覆盖（content = 完整 markdown，含 frontmatter）。 */
    suspend fun writeFile(scope: MemoryScope, path: String, content: String, ifVersion: String?): MemoryWriteResult

    /** 唯一匹配替换（oldStr 匹配 0 或多处即 Rejected）；newStr 空 = 删整行连换行。 */
    suspend fun replaceInFile(
        scope: MemoryScope,
        path: String,
        oldStr: String,
        newStr: String,
        ifVersion: String?,
    ): MemoryWriteResult

    suspend fun appendToFile(scope: MemoryScope, path: String, line: String, ifVersion: String?): MemoryWriteResult

    suspend fun deleteFile(scope: MemoryScope, path: String, ifVersion: String?): MemoryWriteResult

    /** UI 编辑页保存：分字段直写（免版本校验，路径不变；frontmatter 由实现层拼装）。 */
    suspend fun updateFileFields(
        scope: MemoryScope,
        path: String,
        title: String,
        description: String,
        aliases: List<String>,
        body: String,
    ): MemoryWriteResult

    /** 清空整个域（UI 危险操作，须用户确认）。 */
    suspend fun deleteScopeFiles(scope: MemoryScope)

    // ---- 会话状态卡（SESSION 域，方案 D6 锚点版本链）----

    /** 取锚在当前链祖先集里的最新卡版本（分叉各自演进互不污染）；无匹配返回 null。 */
    suspend fun readSceneCard(sessionId: String, ancestorMessageIds: Set<String>): MemorySceneCard?

    /** 取最新版本（不看锚；编辑页 / 整理器基线用）。 */
    suspend fun readLatestSceneCard(sessionId: String): MemorySceneCard?

    /** 覆写 = 追加新版本行（锚当前链尾），返回新版本。 */
    suspend fun writeSceneCard(sessionId: String, anchorMessageId: String, content: String): MemorySceneCard

    /** 会话记忆清理：删全部卡版本 + SESSION 域进度行。 */
    suspend fun deleteSessionMemory(sessionId: String)

    /** GLOBAL 域进度按消息 id 清（会话删除联动，分批调用；悬挂行无害、此为卫生清理）。 */
    suspend fun deleteGlobalProgressByMessages(messageIds: List<String>)

    // ---- 沉淀历史（M3 后演进·用户拍板：三域键各查各的，可清空）----

    /** 该域的沉淀 run 历史（倒序限量持久列表；含失败 run）。 */
    fun runsFlow(scope: MemoryScope): Flow<List<MemoryConsolidationRun>>

    /** 清空该域的沉淀历史（只清历史，不动记忆本体）。 */
    suspend fun clearRuns(scope: MemoryScope)
}
