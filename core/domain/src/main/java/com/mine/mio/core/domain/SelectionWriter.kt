package com.mine.mio.core.domain

import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

// 选中态的落盘写者：一切落盘走单队列、单消费者串行执行，落盘序恒等于调用序
internal class SelectionWriter(
    scope: CoroutineScope,
    private val store: SelectionStore,
    private val sessionRepo: SessionRepository,
    // 切助手的候选会话归属校验不过时回调：主类撤寄存表 + 撤销内存选中（先于写盘执行）
    private val onCandidateInvalid: (assistantId: String, candidate: String) -> Unit,
) {

    // 落盘意图。值在调用侧取定，不在消费者里现读内存
    internal sealed interface Persist {
        // 模型指针
        data class Model(val id: String) : Persist

        // 会话指针（只动会话键，助手键不碰）
        data class Session(val id: String) : Persist

        // 切助手：助手键 + 其寄存会话 candidate（归属校验在消费者内做）
        data class Assistant(val id: String, val candidate: String) : Persist

        // 深链回跳：助手 + 会话两值均已确定，一笔写齐
        data class AssistantAndSession(val assistantId: String, val sessionId: String) : Persist

        // 切节点重置去重基线：避免目标节点恰好同 id 时被旧节点缓存吞掉落盘
        data object Reset : Persist
    }

    // 消费者依次与上一次成功写入比对，包含队列中排在当前意图前面的写入。
    private var persistedModelId: String? = null
    private var persistedSessionId: String? = null
    private var persistedAssistantId: String? = null

    private val writes = Channel<Persist>(Channel.UNLIMITED)

    init { scope.launch { consumeWrites() } }

    // 同步入队（入队序 = 调用序；UNLIMITED ⇒ 恒成功不丢意图）
    fun enqueue(cmd: Persist) { writes.trySend(cmd) }

    // 消费者（唯一写者）：FIFO 串行执行；单笔失败不终结循环、不升级为崩溃
    private suspend fun consumeWrites() {
        for (cmd in writes) {
            try {
                applyWrite(cmd)
            } catch (e: CancellationException) {
                throw e
            } catch (err: Throwable) {
                MineLog.w("SelectionWriter", "选中态落盘失败 ($cmd): ${err.message}")
            }
        }
    }

    // 串行执行一笔落盘意图（分派表见 Persist）
    private suspend fun applyWrite(cmd: Persist) {
        when (cmd) {
            Persist.Reset -> {
                persistedModelId = null
                persistedSessionId = null
                persistedAssistantId = null
            }
            is Persist.Model -> {
                if (persistedModelId == cmd.id) return
                store.setModelId(cmd.id)
                persistedModelId = cmd.id
            }
            is Persist.Session -> {
                if (persistedSessionId == cmd.id) return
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

    // 助手 + 会话一次写齐；写成功后推进会话基准
    private suspend fun persistAssistantAndSession(assistantId: String, sessionId: String) {
        if (persistedAssistantId == assistantId && persistedSessionId == sessionId) return
        store.setAssistantAndSession(assistantId, sessionId)
        persistedAssistantId = assistantId
        persistedSessionId = sessionId
    }
}