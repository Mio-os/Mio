package com.mine.mio.core.agent

import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.ToolCall

// AgentLoop 单测端口夹具（自 AgentLoopTest 拆出守 300 硬门，同 RecordingRecorder 先例）：
// 脚本化步结果 + 可选步内钩子；steerInjection 开关决定轮内注入支持（false = 循环回退收段语义）。
internal class FakePorts(
    private val script: List<AgentStepResult>,
    private val onRequest: ((Int) -> Unit)? = null,
    private val onBeforeNext: ((Int, List<PromptMessage>) -> List<PromptMessage>)? = null,
    private val rewriteAt: Int? = null,
    private val assistantOverride: PromptMessage? = null,
    // 轮内注入开关：false = 不支持（循环回退收段语义）
    private val steerInjection: Boolean = false,
    // 注入动作抛异常（两段式领取测试：未 confirm 的插话必须留在档）
    private val steerThrows: Boolean = false,
    // 逐请求组装（REQ 级重拼）：null = 恒等回 input；非 null = 按 step 现造前缀（模拟现读库）
    private val onAssemble: ((Int) -> List<PromptMessage>)? = null,
    private val receiptContext: RunContext? = null,
    private val onPrefixRevision: (() -> Any?)? = null,
) : AgentPorts<List<PromptMessage>> {

    val requestedMessages = mutableListOf<List<PromptMessage>>()
    val finished = mutableListOf<AgentRunResult>()
    // 每次 assemble 被调用的 step（重拼契约断言用）
    val assembledSteps = mutableListOf<Int>()
    // 分段收尾次数（立即插话打断本段）。
    var segments = 0
    var toolsExecuted = 0
    var finalSummaries = 0
    // 领到的插话（轮内注入时）。
    var claimedSteers: List<PendingInput>? = null

    override fun receiptContext(steer: PendingInput?): RunContext? = receiptContext?.let { steer?.context ?: it }

    override suspend fun assemble(step: Int, input: List<PromptMessage>): List<PromptMessage> {
        assembledSteps += step
        return onAssemble?.invoke(step) ?: input
    }

    override suspend fun prefixRevision(): Any? = onPrefixRevision?.invoke()

    override suspend fun onStepInputs(inputs: List<PendingInput>): Boolean {
        if (steerThrows) error("注入失败：宿主落库异常")
        claimedSteers = inputs
        return steerInjection
    }

    override suspend fun request(step: Int, messages: List<PromptMessage>, keepTailMessages: Int): AgentStepResult {
        requestedMessages += messages
        onRequest?.invoke(step)
        val base = script.getOrElse(step - 1) { script.last() }
        if (step != rewriteAt) return base.copy(assistant = assistantOverride)
        // 模拟溢出恢复：本步改用裁短后的消息表，并把新表交回循环
        val shrunk = messages.filter { it.role == "user" }
        requestedMessages[requestedMessages.lastIndex] = shrunk
        return base.copy(assistant = assistantOverride, rewritten = shrunk)
    }

    override suspend fun requestFinalSummary(step: Int, messages: List<PromptMessage>): AgentStepResult {
        finalSummaries++
        return request(step, messages, 0)
    }

    override suspend fun executeTools(step: Int, calls: List<ToolCall>): AgentToolsResult {
        toolsExecuted++
        return AgentToolsResult(
            messages = calls.map { PromptMessage("tool", listOf("ok"), toolCallId = it.id, toolName = it.name) },
            resultChars = calls.size * 2,
            outcomes = calls.map { AgentToolOutcome(it.id, false, "ok") },
        )
    }

    override suspend fun beforeNextStep(step: Int, messages: List<PromptMessage>): List<PromptMessage> =
        onBeforeNext?.invoke(step, messages) ?: messages

    override suspend fun finish(result: AgentRunResult) {
        finished += result
    }

    override suspend fun finishSegment(result: AgentRunResult) {
        segments++
    }
}
