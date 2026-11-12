package com.mine.minechat.core.domain.tool

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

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
)

// 模型提问总线：挂起点 = ask_user_question 工具 invoke 内部；UI 消费 = feature:chat AskUserDialog。
// 进程级单例、零持久化；取消传播时撤卡（用户点停止 = 问题作废，工具随取消收尾）。
interface QuestionBus {

    // 当前挂起的提问卡（排队序，队首 = 弹窗展示项）。
    val pending: StateFlow<List<PendingQuestion>>

    // 挂起等回答；answer = 用户点选或自填的文本。调用方被取消时实现须撤卡。
    suspend fun ask(question: PendingQuestion): String

    // UI 落答案；questionId 不在挂卡表则静默忽略。
    fun answer(questionId: String, answer: String)
}

// 默认实现：内存挂卡表 + CompletableDeferred；ask 的 finally 保证取消/作答两路都撤卡。
class QuestionBusImpl : QuestionBus {

    private val _pending = MutableStateFlow<List<PendingQuestion>>(emptyList())
    override val pending: StateFlow<List<PendingQuestion>> = _pending.asStateFlow()
    private val waiters = ConcurrentHashMap<String, CompletableDeferred<String>>()

    override suspend fun ask(question: PendingQuestion): String {
        val deferred = CompletableDeferred<String>()
        waiters[question.id] = deferred
        _pending.value = _pending.value + question
        try {
            return deferred.await()
        } finally {
            waiters.remove(question.id)
            _pending.value = _pending.value.filterNot { it.id == question.id }
        }
    }

    override fun answer(questionId: String, answer: String) {
        waiters.remove(questionId)?.complete(answer)
        _pending.value = _pending.value.filterNot { it.id == questionId }
    }
}