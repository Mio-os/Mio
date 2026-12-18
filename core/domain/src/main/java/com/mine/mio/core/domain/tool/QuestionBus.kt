package com.mine.mio.core.domain.tool

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// 一张待答提问卡（#72 M4）：options = 选项（label + 可选说明）；multiSelect = 可多选；
// header = 短标题（多题连发时区分，单题可缺省）。answer = 用户点选的 label（多选「、」连接）或自填文本。
data class QuestionOption(
    val label: String,
    val description: String? = null,
)

data class PendingQuestion(
    val id: String,
    val question: String,
    val options: List<QuestionOption>,
    val multiSelect: Boolean,
    val createdAt: Long,
    val header: String? = null,
    val sessionId: String = "",
    val rootSessionId: String = sessionId,
)

// 模型提问总线：挂起点 = ask_user_question 工具 invoke 内部；UI 消费 = feature:chat AskUserDialog。
// 进程级单例、零持久化；取消传播时撤卡（用户点停止 = 问题作废，工具随取消收尾）。
interface QuestionBus {

    // 当前挂起的提问卡（排队序，队首 = 弹窗展示项）。
    val pending: StateFlow<List<PendingQuestion>>

    // 挂起等回答；answer = 用户点选或自填的文本。调用方被取消时实现须撤卡。
    suspend fun ask(question: PendingQuestion): String

    // UI 落答案；questionId 不在挂卡表则静默忽略。
    fun answer(rootSessionId: String, questionId: String, answer: String)
    fun cancelOwner(rootSessionId: String) {}
    fun cancelSession(sessionId: String) {}
}

// 默认实现：内存挂卡表 + CompletableDeferred；ask 的 finally 保证取消/作答两路都撤卡。
class InteractionUnavailableException : IllegalStateException("当前没有可用的会话交互宿主")

class QuestionBusImpl(private val hasHost: (String) -> Boolean = { true }) : QuestionBus {
    private val lock = Any()

    private val _pending = MutableStateFlow<List<PendingQuestion>>(emptyList())
    override val pending: StateFlow<List<PendingQuestion>> = _pending.asStateFlow()
    private val waiters = mutableMapOf<String, CompletableDeferred<String>>()

    override suspend fun ask(question: PendingQuestion): String {
        val deferred = CompletableDeferred<String>()
        synchronized(lock) {
            if (!hasHost(question.rootSessionId)) throw InteractionUnavailableException()
            waiters[question.id] = deferred
            _pending.value = _pending.value + question
        }
        try {
            return deferred.await()
        } finally {
            synchronized(lock) {
                waiters.remove(question.id)
                _pending.value = _pending.value.filterNot { it.id == question.id }
            }
        }
    }

    override fun answer(rootSessionId: String, questionId: String, answer: String) {
        synchronized(lock) {
            if (_pending.value.none { it.id == questionId && it.rootSessionId == rootSessionId }) return
            waiters.remove(questionId)?.complete(answer)
            _pending.value = _pending.value.filterNot { it.id == questionId }
        }
    }

    override fun cancelOwner(rootSessionId: String) = cancel { it.rootSessionId == rootSessionId }
    override fun cancelSession(sessionId: String) = cancel { it.sessionId == sessionId }

    private fun cancel(matches: (PendingQuestion) -> Boolean) = synchronized(lock) {
        val removed = _pending.value.filter(matches)
        removed.forEach { waiters.remove(it.id)?.completeExceptionally(InteractionUnavailableException()) }
        _pending.value = _pending.value - removed.toSet()
    }
}