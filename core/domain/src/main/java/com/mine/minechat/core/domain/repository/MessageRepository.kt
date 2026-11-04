package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.core.model.SessionTimeline
import com.mine.minechat.core.model.TokenUsage

/**
 * 消息树仓库（仅定义接口，实现在 data 模块）。消息挂在「会话」下，构成一棵消息树：
 * `parent_id`（多轮/树叉）+ `swipe_group_id`/`version_index`/`is_selected`（版本/左右切换）。
 * ChatGPT 式分叉树语义：`parent_id` 指向**具体版本行**（非组代表），每个版本各挂各的下游子树；
 * 左右切换版本 = 切换整棵下游（is_selected 即落库的分支指针）。
 */
interface MessageRepository {
    /**
     * 某会话的**时间线 + 版本图**：
     * 原先「读消息树 + 读版本图」各扫一遍整棵树、中间还可能夹进落库导致两份结果跨快照，
     * 现合并为一次往返 + 单一快照。语义不变：见 [SessionTimeline] 两个字段说明。
     */
    suspend fun getTimeline(sessionId: String): SessionTimeline

    /** 会话内是否已有任何消息（开场白播种前的空判定；`EXISTS` 短路，不拉行）。 */
    suspend fun hasAnyMessage(sessionId: String): Boolean

    /**
     * 追加用户消息（新轮）：swipe_group = 自身 id；[parentId] 指向前一轮**当前选中版本行**（首条为 null）；[parts] 全量落库（含图片/文件附件）。
     * [source] = 消息来源 kind（[com.mine.minechat.core.model.MessageSource]）：UI 发送 = USER，
     * 程序化轮传内核 RunSource（schedule/goal/subagent/job/external）——role 管 prompt 协议语义
     * （恒 user），source 管人类视图（非 user ⇒ UI 渲染触发卡），两者正交。
     */
    suspend fun appendUser(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        parentId: String?,
        source: String = MessageSource.USER,
    ): ChatMessage

    /**
     * 播种开场白（**仅全新会话创建时调用，旧会话永不经此**）：
     * [texts][0] = 主开场白（宏已解析）、其余 = 备用开场白，作为会话根部的一个版本组插入
     * （parentId=null；[groupId] 即主开场白消息 id = 组代表，备用按 version_index 追加同组），
     * [selectedIndex] 版本置为选中；返回**选中版本行**——后续用户消息以其 id 为 parentId 挂在其下
     * （ChatGPT 式分叉树：切换开场白版本 = 切换其下整棵对话子树）。
     */
    suspend fun seedGreeting(
        sessionId: String,
        groupId: String,
        texts: List<String>,
        selectedIndex: Int,
        createdAt: Long,
    ): ChatMessage

    /** 追加助手回复（新轮）：swipe_group = 自身 id；[parentId] = 用户消息 id；[parts] 全量落库（正文存 content、思考分片存 message_part）；[usage]/[stats]/[createdAt]/[finishedAt] 供统计行；[lastUsage] = 最后一轮真实 usage */
    suspend fun appendAssistant(
        sessionId: String,
        id: String,
        parentId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage? = null,
        lastUsage: TokenUsage? = null,
        stats: GenerationStats? = null,
        createdAt: Long = System.currentTimeMillis(),
        finishedAt: Long? = null,
    ): ChatMessage

    /** 重生成：把 [existingId] 那轮新增一个版本并置为选中（parent/swipe_group 沿用原组）；[parts] 全量落库 */
    suspend fun regenerate(
        existingId: String,
        id: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage? = null,
        lastUsage: TokenUsage? = null,
        stats: GenerationStats? = null,
        createdAt: Long = System.currentTimeMillis(),
        finishedAt: Long? = null,
    ): ChatMessage

    /**
     * 插入一条**上下文压缩摘要**行（[id] 由调用方生成，与其他消息同制度），并把它架到链上：
     * 摘要挂在 [foldedToId]（被折叠区间末条）之下，同时把该条原有的孩子整体改挂到摘要名下
     * ⇒ 链从 `… → foldedToId → 后续` 变成 `… → foldedToId → 摘要 → 后续`。
     *
     * 摘要因此是一条**真消息行**（`role = Assistant`，唯一 part = [ChatMessagePart.Summary]），
     * 分叉/切版本零特殊处理；「折叠」只体现在**读取窗口**上——prompt 组装与分页都从最新摘要起算
     * （`ChainWindow`），老行一条不删（`parent_id` 链会断），也仍可被分页往回翻。
     *
     * [modelId] 落在 `message.model_id`（与其他消息同列）。
     *
     * ⚠ **门卫（四条，任一不满足即抛异常，不静默降级）**：`foldedToId` 必须存在、必须与 [sessionId] 同会话、
     * 必须是它那一组的**当前选中行**（= 遍历真正会走到的那一行，判据见 `resolveRepresentative`）、
     * 且必须有下游消息（折叠到链尾 = 把最新几条也压掉，那是压缩计划的 Bug）。
     * 「非选中版本行」这一条尤其关键：挂到遍历走不到的行下 ⇒ 链在那里断掉，
     * **prompt 一条没变、不报错**，表现为「压了但没用」。
     */
    suspend fun insertSummary(
        sessionId: String,
        id: String,
        content: String,
        foldedFromId: String,
        foldedToId: String,
        modelId: String?,
    ): ChatMessage

    /**
     * **展开**：把 [insertSummary] 插进去的那条摘要从链上摘掉，恢复成压缩前的形态
     * （孩子整体改挂回折叠点 + 删摘要行本身，两条在同一事务内）。
     *
     * ⚠ **绝不可用 [delete] 代替**：摘要行下面挂着**整条下游**，而 `parent_id` 自引用是 `ON DELETE CASCADE`
     * ⇒ 直接删这一行会**删掉折叠点之后的整段对话**。本方法先改挂再删，删前还断言它已是叶子。
     *
     * 只准传摘要行 id（按 `summary` 分片判定，传普通消息会抛）：对普通消息执行「改挂+删」等于把它
     * 从链上静默抹掉。摘要行不挂附件，故本操作不触发附件清扫。
     */
    suspend fun unfoldSummary(summaryId: String)

    /** 同组全部版本（左右切换时遍历） */
    suspend fun versionsOf(messageId: String): List<ChatMessage>

    /** 左右切换：把 [messageId]（同组版本）置为当前选中 */
    suspend fun selectVersion(messageId: String)

    /** 删一条消息，级联删其子树（parent 自引用 ON DELETE CASCADE） */
    suspend fun delete(messageId: String)

    /** 编辑消息：把 [parts] 作为同轮**新版本**追加（ChatGPT 式分叉：原版本及其子树保留、可左右切回；新版本不带下游，自它重新生长），并置为当前选中；树字段（parent）沿用原消息。 */
    suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage

    /** 截断到 [messageId]：删除**该版本行**下整棵子树（级联；同组其他版本的子树不受影响），保留该消息本身与之前。用于「用户消息重试」。 */
    suspend fun resetAfter(messageId: String)
}