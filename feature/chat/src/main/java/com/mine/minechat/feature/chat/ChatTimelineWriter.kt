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

/**
 * 在飞生成注册表 + 生成结果落库收尾。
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
 * （性能债务 #10）：流式增量不再逐 delta 直写 [_live]，改为过一个**落屏合并窗口**
 * （[StreamFrameCoalescer]，约一帧一次）。三个 `onDelta` 调用点本来就全汇到 [updateParts]，故此改动
 * 对调用方**零影响**；落库时序与内容也不受影响（收尾走 DB 归一化的 `reload`，不依赖待补发的那份）。
 */
internal class ChatTimelineWriter(
    private val messageRepo: MessageRepository,
    /** 开场白播种协作。 */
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
     * 落屏合并窗口的排期（性能债务 #10）：宿主注入 `scope.launch { delay(STREAM_COALESCE_MS); … }`。
     * 三个 `onDelta` 调用点全部汇到 [updateParts]，故合并只需这一处、调用方一字不改。
     */
    scheduleFlush: (block: () -> Unit) -> Unit,
) {

    /** 增量落屏合并器（每个窗口每个在飞生成至多写一次；判据与语义见 [StreamFrameCoalescer]）。 */
    private val coalescer = StreamFrameCoalescer(scheduleFlush = scheduleFlush, onFlush = ::commitParts)

    /**
     * 已删除会话的墓碑：删除用例在**取消生成之前**登记，此后所有落库入口（用户消息 / 回复 / 重生成）
     * 一律静默跳过。没有它，删除与落库的竞态会把 FK 异常抛到用户面前（甚至崩在发送链路上）。
     * 进程内只增不减（会话 id 是 UUID，不会复用）；每项几十字节，可接受。
     */
    private val deletedSessions = mutableSetOf<String>()

    /** 登记会话已删（删除用例调用；必须先于取消/删库，才能挡住已经越过挂起点的迟到写）。 */
    fun markDeleted(sessionId: String) {
        deletedSessions += sessionId
    }

    /** 该会话是否已被删除（落库入口的统一门卫）。 */
    fun isDeleted(sessionId: String): Boolean = sessionId in deletedSessions

    /** 指定会话的全部在飞生成令牌（删除时按会话取消用；正常至多一条）。 */
    fun liveTokensFor(sessionId: String): List<String> =
        _live.value.values.filter { it.sessionId == sessionId }.map { it.replyId }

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
        onPersisted(sessionId, parts)
    }

    /**
     * 回复的挂链锚 = **收口落库时刻的链尾**（空链回退调用方原锚）。
     *
     * 为什么不能固定用本轮起始用户消息：生成中领取的插话已在链上长成 `U → S1 → S2`
     * （见 ChatGenerationHostActions.persistSteerClaimed）——回复是这整段的回答，必须挂最后一个 S 之下。
     * 挂 U 会变**兄弟**：flattenTimeline 按 createdAt 取最早孩子，回复（createdAt = 轮起时刻，早于插话）
     * 会把插话挤出主链 ⇒「写进去了却看不见」（2026-11-02 根因定罪）。
     * 无插话时链尾就是起始用户消息 ⇒ 与旧行为逐字节等价（零插话路径零变化）。
     */
    suspend fun replyAnchor(sessionId: String, fallback: String): String =
        messageRepo.getTimeline(sessionId).messages.lastOrNull()?.id ?: fallback

    /** 重生成收尾：落库新版本（parts 全量）→ 刷新目标会话时间线（顺序契约同 [persistReply]）。 */
    suspend fun persistRegenerate(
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
        onPersisted(sessionId, parts)
    }


    /**
     * 用户消息落库（发送流程调用；自 [ChatSessionManager] 迁入——该文件撞 300 行硬门，
     * 且本方法属「落库域」，与 persistReply / persistRegenerate 同族）。新会话首条时先把待发虚拟
     * 开场白播种成会话根部真实版本组（旧会话无待发态、天然不受影响），用户消息挂**开场白当前
     * 选中版本行**之下；无开场白则挂前一轮**当前选中版本行**（首条为 null；虚拟 id 不参与挂链）。
     * [assistant] = 本次发送的目标助手，透传 [ChatGreetingSeeder.persistPending] 做待发态校验
     * （防旧助手开场白错播）。
     *
     * ⚠ [history] 应是**完整链**（调用方经 `chainForPrompt` 回补）：锚取的是它的末条真消息，
     * 而分页窗口的末条与整链末条虽通常同一条，回补后的链才是 DB 真相（也免掉「窗口恰好没跟上」的推理）。
     *
     * @return false = 会话已在落库前被删除（墓碑命中），调用方不得再选中/触发生成。
     */
    suspend fun appendUser(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        history: List<ChatMessage>,
        assistant: Assistant,
    ): Boolean {
        if (isDeleted(sessionId)) return false
        val greetingAnchorId = greetings.persistPending(sessionId, nextId(), assistant)
        messageRepo.appendUser(
            sessionId = sessionId,
            id = id,
            parts = parts,
            parentId = greetingAnchorId ?: history.lastOrNull { !greetings.isVirtual(it.id) }?.id,
        )
        return true
    }
}

/**
 * 落库时目标会话已被删（墓碑命中）。
 *
 * 刻意继承 [CancellationException] 而不是普通异常：生成管线对取消是**静默**收尾
 * （不弹失败通知、不包装「已保留」），这正是「用户删了会话」应有的语义。
 * 抛普通异常会走 [com.mine.minechat.feature.chat.ChatGenerationLauncher] 的失败投递，
 * 用户会在删除之后收到一条与已删会话相关的错误通知。
 */
internal class SessionDeletedException(sessionId: String) :
    CancellationException("会话已删除，丢弃迟到落库：$sessionId")