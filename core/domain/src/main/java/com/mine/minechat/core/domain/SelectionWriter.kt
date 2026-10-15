package com.mine.minechat.core.domain

import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * 「当前选中」的**落盘写者**（自 ChatSelection 拆出，2026-10-15——原文件撞单 .kt 300 行硬门，
 * 按「超即拆」铁律拆分；语义边界 = 「选中态（内存真值）」留在原类，「落盘」归本类）。
 *
 * 一切选中落盘走 [writes] 单队列、单消费者**串行**执行，落盘序恒等于调用序
 * （2026-09-26 性能债务 #13）。病根：原先每处落盘各自 `scope.launch{}`，而 scope 是多线程
 * `Dispatchers.IO` ⇒ 两次快速切换派生出两个**并行竞争**的协程，先发的可能后落，盘上最终留下
 * 的是用户已经切走的那个指针，SP 镜像与 DataStore 也会互相不一致。否掉的替代：`Mutex` 只保证
 * 互斥不保证顺序；`Dispatchers.IO.limitedParallelism(1)` 的顺序性靠未文档化实现细节——
 * 本条要的恰恰是「顺序即正确性」，故显式队列。`UNLIMITED` + 永不 `close()` ⇒ `trySend`
 * 恒成功、不丢意图；队列只在「一瞬多切」时短暂积压，每笔本身是毫秒级小写入。
 */
internal class SelectionWriter(
    scope: CoroutineScope,
    private val store: SelectionStore,
    private val sessionRepo: SessionRepository,
    /**
     * 切助手的候选会话归属校验不过时回调：主类撤寄存表 + 精确撤销内存选中（撤「仍等于乐观值」
     * 的那笔，不踩期间用户新选中）。**先于本笔写盘执行**——内存纠偏不依赖盘写成功（写盘失败
     * 时指针停在旧值，下次选中会重写，重启亦有权威校验兜底）。
     */
    private val onCandidateInvalid: (assistantId: String, candidate: String) -> Unit,
) {

    /** 落盘意图。值在**调用侧**取定，不在消费者里现读内存 —— 现读会把中间态一并跳过。 */
    internal sealed interface Persist {
        /** 模型指针。 */
        data class Model(val id: String) : Persist

        /** 会话指针（只动会话键，助手键不碰）。 */
        data class Session(val id: String) : Persist

        /** 切助手：助手键 + 其寄存会话 [candidate]（归属校验在消费者内做，故与其它写同序）。 */
        data class Assistant(val id: String, val candidate: String) : Persist

        /** 深链回跳：助手 + 会话两值均已确定，一笔写齐。 */
        data class AssistantAndSession(val assistantId: String, val sessionId: String) : Persist
    }

    /**
     * 同值去重基准（2026-09-25）：「最近一次**真正写盘成功**的值」，null = 从未写过（⇒ 首次必写）。
     * 只在消费者**写成功后**推进；主类入队前读——「已入队未落盘」窗口只会多写一笔同值（无害），
     * 不会漏写；反过来才错。⚠ 不可改用内存 StateFlow 当基准：revoke 会把内存置 null 而不写盘
     * ⇒ 永久漏写一次失效 id；⚠ 也不可用 SP 镜像当基准：镜像**领先** DataStore，崩溃窗口内
     * 读到的镜像值可能从未落过权威源 ⇒ 误跳过首次真实写。基准只由「写成功」这一事件推进。
     */
    internal var persistedModelId: String? = null
    internal var persistedSessionId: String? = null

    private val writes = Channel<Persist>(Channel.UNLIMITED)

    init { scope.launch { consumeWrites() } }

    /** 同步入队（调用侧恒不在协程里发 ⇒ 入队序 = 调用序；`UNLIMITED` ⇒ 恒成功不丢意图）。 */
    fun enqueue(cmd: Persist) { writes.trySend(cmd) }

    /**
     * 消费者（唯一写者）：按 FIFO 串行执行。单笔失败**不得终结消费循环**（循环若死则此后所有
     * 落盘静默全丢），也不升级为崩溃——有意的取舍（脏数据 vs 崩溃，取脏数据）：该指针停在旧值，
     * 用户下次选中会重写。
     */
    private suspend fun consumeWrites() {
        for (cmd in writes) {
            try {
                applyWrite(cmd)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }
    }

    /** 串行执行一笔落盘意图（唯一写者内部；分派表见 [Persist]）。 */
    private suspend fun applyWrite(cmd: Persist) {
        when (cmd) {
            is Persist.Model -> {
                store.setModelId(cmd.id)
                persistedModelId = cmd.id
            }
            is Persist.Session -> {
                store.setSessionId(cmd.id)
                persistedSessionId = cmd.id
            }
            is Persist.AssistantAndSession -> persistAssistantAndSession(cmd.assistantId, cmd.sessionId)
            is Persist.Assistant -> when {
                cmd.candidate.isBlank() -> persistAssistantAndSession(cmd.id, "")
                sessionRepo.getById(cmd.candidate)?.assistantId == cmd.id ->
                    persistAssistantAndSession(cmd.id, cmd.candidate)
                else -> {
                    onCandidateInvalid(cmd.id, cmd.candidate)
                    persistAssistantAndSession(cmd.id, "")
                }
            }
        }
    }

    /** 助手 + 会话一次写齐；写成功后推进会话基准（助手指针无去重路径，故不设基准）。 */
    private suspend fun persistAssistantAndSession(assistantId: String, sessionId: String) {
        store.setAssistantAndSession(assistantId, sessionId)
        persistedSessionId = sessionId
    }
}
