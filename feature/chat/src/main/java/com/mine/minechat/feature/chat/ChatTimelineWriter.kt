package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

// 在飞生成注册表 + 生成结果落库收尾：注册表键 = LiveGeneration.replyId（会话内唯一），
// [_live] 全项目只准本类写；流式增量经 StreamFrameCoalescer 落屏合并窗口（约一帧一次）。
// T9.3：实现 core:domain TurnPresenter 端口——core 管道（orchestrate）经接口够到本类，乐观上屏/流式合并留表现层。
internal class ChatTimelineWriter(
    private val messageRepo: MessageRepository,
    // 开场白播种协作。
    private val greetings: ChatGreetingSeeder,
    // 新行 id 生成（宿主注入 `sessions::nextId` = UUID v4）。
    private val nextId: () -> String,
    private val _live: MutableStateFlow<Map<String, LiveGeneration>>,
    // 读该会话最新时间线 → 写它的缓存（仅当它正被显示才写屏）；由宿主注入 `sessions.reload(sid)`。
    private val reload: suspend (String) -> Unit,
    // 落库成功回调（会话 id + 最终 parts）：完成通知挂这里，「内容真的进库」是一次生成唯一的正常终局判据。
    private val onPersisted: (String, String, List<ChatMessagePart>) -> Unit = { _, _, _ -> },
    private val onCompletedReply: (String, String, com.mine.minechat.core.model.RunSource?, com.mine.minechat.core.model.RunContext) -> Unit = { _, _, _, _ -> },
    // 落屏合并窗口的排期（宿主注入 `scope.launch { delay(STREAM_COALESCE_MS); … }`）。
    scheduleFlush: (block: () -> Unit) -> Unit,
) : com.mine.minechat.core.domain.session.TurnPresenter {

    // 增量落屏合并器（每个窗口每个在飞生成至多写一次；判据与语义见 [StreamFrameCoalescer]）。
    private val coalescer = StreamFrameCoalescer(scheduleFlush = scheduleFlush, onFlush = ::commitParts)

    // 已删除会话的墓碑：删除用例在取消生成之前登记，此后所有落库入口一律静默跳过（挡住删除与落库的竞态）。
    private val deletedSessions = mutableSetOf<String>()

    // ---- TurnPresenter 端口（T9.3）：core 管道经接口够到本类 ----

    // 端口形态登记（三参展开为 LiveGeneration；表现层私有形状不外泄）。
    // 端口不带模型（core 只签名不带库主键语义），模型身份由 UI 侧自带登记路径写；
    // 程序化轮走这条 ⇒ modelId = null，消息头回落当前模型（真值于落库时由 modelId 列补齐）。
    override fun register(replyId: String, sessionId: String, assistantId: String) =
        register(LiveGeneration(replyId = replyId, sessionId = sessionId, assistantId = assistantId))

    // 登记会话已删（删除用例调用；必须先于取消/删库，才能挡住已经越过挂起点的迟到写）。
    fun markDeleted(sessionId: String) {
        deletedSessions += sessionId
    }

    // 该会话是否已被删除（落库入口的统一门卫）。
    fun isDeleted(sessionId: String): Boolean = sessionId in deletedSessions

    // 指定会话的全部在飞生成令牌（删除时按会话取消用；正常至多一条）。
    fun liveTokensFor(sessionId: String): List<String> =
        _live.value.values.filter { it.sessionId == sessionId }.map { it.replyId }

    // 指定会话的在飞生成态（UI 派生叠加用）。
    fun liveFor(sessionId: String?): LiveGeneration? = _live.value.liveFor(sessionId)

    // 令牌维度的在飞态：收尾方（launcher）要在摘除前取「本轮所属会话」——插话送达按它走，不读显示态。
    fun live(token: String): LiveGeneration? = _live.value[token]

    // 指定会话是否有生成在飞（门卫与「停止」按钮唯一判据）。
    fun isGenerating(sessionId: String?): Boolean = _live.value.isGeneratingFor(sessionId)

    // 全局是否还有生成在飞（Phase 2 ongoing 通知用）。
    fun hasAnyGeneration(): Boolean = _live.value.isNotEmpty()

    // 登记一次生成（点发送 / 点重生成瞬间**同步**调用：门卫立即生效，不等 suspend 的建会话/读库）。
    fun register(live: LiveGeneration) {
        _live.update { it + (live.replyId to live) }
    }

    // 把新会话槽位的生成态挂到真实会话 id 上（新会话首发的 ensureSession 之后调用）；句柄不变，无须重绑。
    fun attachSession(replyId: String, sessionId: String) {
        _live.update { m -> m[replyId]?.let { m + (replyId to it.copy(sessionId = sessionId)) } ?: m }
    }

    // 流式增量：交给合并窗口——窗口尾随补发，每个窗口至多落屏一次；[parts] 是全量快照，合并只影响「什么时候写」。
    fun updateParts(replyId: String, parts: List<ChatMessagePart>) {
        coalescer.submitParts(replyId, parts)
    }

    // 流式期实时统计（req 数 / token 估算 / 活体耗时）：与内容共用同一合并窗口，各写各的槽。
    fun updateLiveStats(replyId: String, usage: TokenUsage, stats: GenerationStats) {
        coalescer.submitStats(replyId, usage, stats)
    }

    // 真正写 [_live]（合并窗口的唯一落点）。O(1) 一次 map 覆盖，**不重建消息列表**——叠加由派生流按需做。
    private fun commitParts(replyId: String, parts: List<ChatMessagePart>, usage: TokenUsage?, stats: GenerationStats?) {
        _live.update { m ->
            m[replyId]?.let { m + (replyId to it.copy(parts = parts, usage = usage, stats = stats)) } ?: m
        }
    }

    // 摘掉在飞态（收尾终局；幂等——落库路径与宿主 `finally` 都会调）。先丢弃待补发，防「已摘除又补写」。
    override fun remove(replyId: String) {
        coalescer.clear(replyId)
        _live.update { it - replyId }
    }

    // 新轮收尾：助手回复落库（parts 全量）→ reload → 摘在飞态 → 完成通知——reload 必须先于摘除，
    // 否则屏上会先少掉流式气泡再补上（肉眼可见的一帧空洞）。
    override suspend fun persistReply(
        replyId: String,
        sessionId: String,
        parentId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        lastUsage: TokenUsage?,
        stats: GenerationStats?,
        startedAt: Long,
        finishedAt: Long,
    ) {
        if (isDeleted(sessionId)) {
            remove(replyId)
            throw SessionDeletedException(sessionId)
        }
        messageRepo.appendAssistant(
            sessionId, replyId,
            parentId = parentId,
            parts = parts,
            modelId = modelId,
            usage = usage,
            lastUsage = lastUsage,
            stats = stats,
            createdAt = startedAt,
            finishedAt = finishedAt,
        )
        reload(sessionId)
        remove(replyId)
        onPersisted(sessionId, replyId, parts)
        kotlin.coroutines.coroutineContext[com.mine.minechat.core.domain.automation.CompletedReplySource]?.let {
            onCompletedReply(sessionId, replyId, it.source, it.context)
        }
    }

    // 重生成收尾：落库新版本（parts 全量）→ 刷新目标会话时间线（顺序契约同 [persistReply]）。
    override suspend fun persistRegenerate(
        replyId: String,
        sessionId: String,
        existingId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        lastUsage: TokenUsage?,
        stats: GenerationStats?,
        startedAt: Long,
        finishedAt: Long,
    ) {
        if (isDeleted(sessionId)) {
            remove(replyId)
            throw SessionDeletedException(sessionId)
        }
        messageRepo.regenerate(
            existingId, replyId,
            parts = parts,
            modelId = modelId,
            usage = usage,
            lastUsage = lastUsage,
            stats = stats,
            createdAt = startedAt,
            finishedAt = finishedAt,
        )
        reload(sessionId)
        remove(replyId)
        onPersisted(sessionId, replyId, parts)
        kotlin.coroutines.coroutineContext[com.mine.minechat.core.domain.automation.CompletedReplySource]?.let {
            onCompletedReply(sessionId, replyId, it.source, it.context)
        }
    }


    // 用户消息落库（发送流程调用）：新会话首条时先播种待发虚拟开场白为根部真实版本组，
    // 用户消息挂其选中版本行之下；无开场白则挂前一轮选中版本行。
    // history 应是完整链（调用方经 chainForPrompt 回补）；返回 false = 会话已被删（墓碑命中）。
    suspend fun appendUser(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        history: List<ChatMessage>,
        assistant: Assistant,
    ): ChatMessage? {
        if (isDeleted(sessionId)) return null
        val greetingAnchorId = greetings.persistPending(sessionId, nextId(), assistant)
        return messageRepo.appendUser(
            sessionId = sessionId,
            id = id,
            parts = parts,
            parentId = greetingAnchorId ?: history.lastOrNull { !greetings.isVirtual(it.id) }?.id,
        )
    }
}

// 落库时目标会话已被删（墓碑命中）。刻意继承 CancellationException：生成管线对取消是静默收尾，
// 正是「用户删了会话」应有的语义。
internal class SessionDeletedException(sessionId: String) :
    CancellationException("会话已删除，丢弃迟到落库：$sessionId")
