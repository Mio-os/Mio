package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * 在飞生成注册表 + 生成结果落库收尾（自 [ChatSessionManager] 拆出，2026-09-25 进程级宿主整改）。
 *
 * 拆出的原因：这两件事的**生命周期与页面无关**——一个把流式内容寄存在会话维度（供 UI 派生），
 * 一个把结果写进库并刷新该会话缓存；而旧 `ChatSessionManager.persistReply/persistRegenerate`
 * 收尾时干了两件与「当前显示会话」耦合的事：`reload()` 读的是**当前选中**会话、`generating=false`
 * **无条件**写（其 KDoc 自认的窄竞态：僵尸协程的收尾会提前熄灭新生成的标志位）。本类的收尾序列
 * 把两者一并消除（见 [persistReply] KDoc 的收尾三步）。
 *
 * 注册表的键 = [LiveGeneration.replyId]（= 流式中气泡的消息 id，会话内唯一），故本类所有方法
 * 都以该 id 为句柄，不额外引入令牌概念。
 *
 * **单一写者契约**：[_live] 全项目**只准本类写**；`generating` / `awaitingFirstToken` 由宿主的派生流
 * 从 [_live] 算出，任何地方都不得直接写这两个字段。
 *
 * 2026-09-25（性能债务 #10）：流式增量不再逐 delta 直写 [_live]，改为过一个**落屏合并窗口**
 * （[StreamFrameCoalescer]，约一帧一次）。三个 `onDelta` 调用点本来就全汇到 [updateParts]，故此改动
 * 对调用方**零影响**；落库时序与内容也不受影响（收尾走 DB 归一化的 `reload`，不依赖待补发的那份）。
 */
internal class ChatTimelineWriter(
    private val messageRepo: MessageRepository,
    /** 开场白播种协作（[appendUser] 新会话首发时先播种再挂链；2026-10-16 随 appendUser 迁入）。 */
    private val greetings: ChatGreetingSeeder,
    /** 新行 id 生成（宿主注入 `sessions::nextId` = UUID v4；同随 appendUser 迁入）。 */
    private val nextId: () -> String,
    private val _live: MutableStateFlow<Map<String, LiveGeneration>>,
    /** 读该会话最新时间线 → 写它的缓存（仅当它正被显示才写屏）；由宿主注入 `sessions.reload(sid)`。 */
    private val reload: suspend (String) -> Unit,
    /**
     * 落库成功回调（会话 id + 最终 parts）：Phase 2 的完成通知挂在这里——**「内容真的进库」是
     * 一次生成唯一的正常终局判据**（取消 / 早退 / 失败都不经过本类，故不会误报「回复已生成」）。
     * 挂在本类而非三处 persist 调用点，是为了让将来新增落库路径不会漏掉通知。
     */
    private val onPersisted: (String, List<ChatMessagePart>) -> Unit = { _, _ -> },
    /**
     * MVU ⑤⑥生成收尾（2026-10-10 接线）：**助手消息行落库之后**调（传新行 id + 在飞注册表里的
     * assistantId + 最终 parts），由注入方（`ChatVariableUpdater`）完成「取底 → 解析 → upsert」。
     * 位置在 `messageRepo` 之后、`reload` 之前——消息行已在库，D5 祖先链才走得动。
     * ⚠ 本回调**永不抛**是硬契约（实现方自裹 runCatching）：收尾三步顺序必须走完，消息完整性 >
     * 变量行；这里再裹一层兜底，防将来换实现把契约踩破（吞掉也只丢变量快照，落库/摘在飞不受累）。
     */
    private val updateVariables: suspend (String, String?, List<ChatMessagePart>) -> Unit = { _, _, _ -> },
    /**
     * 落屏合并窗口的排期（性能债务 #10）：宿主注入 `scope.launch { delay(STREAM_COALESCE_MS); … }`。
     * 三个 `onDelta` 调用点全部汇到 [updateParts]，故合并只需这一处、调用方一字不改。
     */
    scheduleFlush: (block: () -> Unit) -> Unit,
) {

    /** 增量落屏合并器（每个窗口每个在飞生成至多写一次；判据与语义见 [StreamFrameCoalescer]）。 */
    private val coalescer = StreamFrameCoalescer(scheduleFlush = scheduleFlush, onFlush = ::commitParts)

    /** 指定会话的在飞生成态（UI 派生叠加用）。 */
    fun liveFor(sessionId: String?): LiveGeneration? = _live.value.liveFor(sessionId)

    /** 指定会话是否有生成在飞（门卫与「停止」按钮唯一判据）。 */
    fun isGenerating(sessionId: String?): Boolean = _live.value.isGeneratingFor(sessionId)

    /** 全局是否还有生成在飞（Phase 2 ongoing 通知用）。 */
    fun hasAnyGeneration(): Boolean = _live.value.isNotEmpty()

    /** 登记一次生成（点发送 / 点重生成瞬间**同步**调用：门卫立即生效，不等 suspend 的建会话/读库）。 */
    fun register(live: LiveGeneration) {
        _live.update { it + (live.replyId to live) }
    }

    /**
     * 把新会话槽位的生成态挂到真实会话 id 上（新会话首发的 `ensureSession` 之后调用）。
     * 句柄不变 ⇒ 在飞 Job / 落库回调无须重绑。会话已被收尾清理时静默。
     */
    fun attachSession(replyId: String, sessionId: String) {
        _live.update { m -> m[replyId]?.let { m + (replyId to it.copy(sessionId = sessionId)) } ?: m }
    }

    /** 收到首个内容 delta：退出「等待首响应」（胶囊描边由闪烁转旋转）与轮间等待（工具循环多轮每轮都会来一次）。 */
    fun markFirstToken(replyId: String) {
        _live.update { m -> m[replyId]?.let { m + (replyId to it.copy(awaitingFirstToken = false, awaitingRound = false)) } ?: m }
    }

    /** 工具轮收尾（结果已回填、即将发下一轮请求）：亮「轮间等待」转圈，下一轮首 delta 由 [markFirstToken] 熄灭。 */
    fun markRoundAwaiting(replyId: String) {
        _live.update { m -> m[replyId]?.let { m + (replyId to it.copy(awaitingRound = true)) } ?: m }
    }

    /**
     * 流式增量：交给合并窗口（性能债务 #10）——窗口尾随补发，**每个窗口至多落屏一次**。
     * 传进来的 [parts] 是**全量快照**，故合并只影响「什么时候写」不影响「写什么」。
     */
    fun updateParts(replyId: String, parts: List<ChatMessagePart>) {
        coalescer.submit(replyId, parts)
    }

    /** 真正写 [_live]（合并窗口的唯一落点）。O(1) 一次 map 覆盖，**不重建消息列表**——叠加由派生流按需做。 */
    private fun commitParts(replyId: String, parts: List<ChatMessagePart>) {
        _live.update { m -> m[replyId]?.let { m + (replyId to it.copy(parts = parts)) } ?: m }
    }

    /** 摘掉在飞态（收尾终局；幂等——落库路径与宿主 `finally` 都会调）。先丢弃待补发，防「已摘除又补写」。 */
    fun remove(replyId: String) {
        coalescer.clear(replyId)
        _live.update { it - replyId }
    }

    /**
     * 新轮收尾：助手回复落库（parts 全量，思考分片进 message_part）→ 刷新目标会话时间线。
     *
     * ⚠ **三步顺序即契约**：
     * ① 落库 → ② `reload(sessionId)`（**显式目标会话**：只写它的缓存，仅当它正被显示才写屏）→
     * ③ 摘掉在飞态（叠加随之失效）→ ④ `generating` 由派生流自动重算 →
     * ⑤ 完成通知（[onPersisted]，用户正看着该会话时不发）。
     * **② 必须先于 ③**：reload 期间会挂起（Room 查询），若先摘在飞态，屏上会先少掉流式气泡、
     * 等 DB 结果回来再补上——肉眼可见「回复消失又出现」的一帧空洞。按此顺序则无缝切换：
     * reload 写屏时基底已含刚落库的这条，叠加分支 `any { it.id == replyId }` 命中 ⇒ 原位换成
     * DB 归一化后的同一条，摘除后画面不变。代价只是归一化前多显示一帧 raw parts（可忽略）。
     */
    suspend fun persistReply(
        replyId: String,
        sessionId: String,
        parentId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        stats: GenerationStats?,
        startedAt: Long,
        finishedAt: Long,
    ) {
        messageRepo.appendAssistant(
            sessionId, replyId,
            parentId = parentId,
            parts = parts,
            modelId = modelId,
            usage = usage,
            stats = stats,
            createdAt = startedAt,
            finishedAt = finishedAt,
        )
        runVariableUpdate(replyId, parts)
        reload(sessionId)
        remove(replyId)
        onPersisted(sessionId, parts)
    }

    /** 重生成收尾：落库新版本（parts 全量）→ 刷新目标会话时间线（顺序契约同 [persistReply]）。 */
    suspend fun persistRegenerate(
        replyId: String,
        sessionId: String,
        existingId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        stats: GenerationStats?,
        startedAt: Long,
        finishedAt: Long,
    ) {
        messageRepo.regenerate(
            existingId, replyId,
            parts = parts,
            modelId = modelId,
            usage = usage,
            stats = stats,
            createdAt = startedAt,
            finishedAt = finishedAt,
        )
        // 重生成的新版本是兄弟分支（parent = 被替换版本的 parent）⇒ 取底走新行自己的祖先链，
        // 旧版本的快照不进底（D5 分叉语义零特殊处理）——见 ChatVariableUpdater KDoc。
        runVariableUpdate(replyId, parts)
        reload(sessionId)
        remove(replyId)
        onPersisted(sessionId, parts)
    }

    /** MVU 收尾兜底（见 [updateVariables] KDoc 的硬契约）：实现方已保证不抛，这里防的是「换实现踩破契约」。 */
    private suspend fun runVariableUpdate(replyId: String, parts: List<ChatMessagePart>) {
        runCatching { updateVariables(replyId, _live.value[replyId]?.assistantId, parts) }
            .onFailure { MineLog.w("ChatTimelineWriter", "MVU 收尾钩子异常（已吞，收尾三步继续）：reply=$replyId", it) }
    }

    /**
     * 用户消息落库（发送流程调用；2026-10-16 自 [ChatSessionManager] 迁入——该文件撞 300 行硬门，
     * 且本方法属「落库域」，与 persistReply / persistRegenerate 同族）。新会话首条时先把待发虚拟
     * 开场白播种成会话根部真实版本组（旧会话无待发态、天然不受影响），用户消息挂**开场白当前
     * 选中版本行**之下；无开场白则挂前一轮**当前选中版本行**（首条为 null；虚拟 id 不参与挂链）。
     * [assistant] = 本次发送的目标助手，透传 [ChatGreetingSeeder.persistPending] 做待发态校验
     * （防旧助手开场白错播）。
     *
     * ⚠ [history] 应是**完整链**（调用方经 `chainForPrompt` 回补）：锚取的是它的末条真消息，
     * 而分页窗口的末条与整链末条虽通常同一条，回补后的链才是 DB 真相（也免掉「窗口恰好没跟上」的推理）。
     */
    suspend fun appendUser(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        history: List<ChatMessage>,
        assistant: Assistant,
    ) {
        val greetingAnchorId = greetings.persistPending(sessionId, nextId(), assistant)
        messageRepo.appendUser(
            sessionId = sessionId,
            id = id,
            parts = parts,
            parentId = greetingAnchorId ?: history.lastOrNull { !greetings.isVirtual(it.id) }?.id,
        )
    }
}