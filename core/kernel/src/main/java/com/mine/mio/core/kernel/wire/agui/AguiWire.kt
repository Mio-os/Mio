package com.mine.mio.core.kernel.wire.agui

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.kernel.KernelEvent
import com.mine.mio.core.kernel.KernelEventEnvelope
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// AG-UI 方言桥（方案 D4/D5，独立可删位：官方出 Kotlin Agent SDK 即整删换 adapter）：
// 纯函数翻译件，零网络零传输——出向 = 内核信封事件 → AG-UI 事件 JsonObject 序列；
// 入向 = RunAgentInput → TurnRequest.Send（Regenerate 无 AG-UI 对应语义，不做，D8）。
// 「桥是翻译不是实现」：内核只发事实，表现性括号（START/END）由状态机合成；写端严格、读端宽容。
object AguiWire {

    // 桥状态（per-session；会话内核级串行 ⇒ 同时至多一条 open run）。
    // RUN 终结到达即整体清账；热订阅接续（openRun 为空）= 无头中间事实一律丢弃，不猜历史。
    data class State(
        val openRunId: String? = null,
        val msgOpen: Boolean = false,
        val reasoningOpen: Boolean = false,
        val seenRunError: Boolean = false,
    )

    data class Translation(val events: List<JsonObject>, val state: State)

    // 单信封翻译：喂任何传输壳（SSE/WS/进程内测试）都行；未知/不映射的内核型 → 空序列、状态不动。
    fun translate(envelope: KernelEventEnvelope, state: State = State()): Translation = when (val e = envelope.event) {
        is KernelEvent.TurnStarted -> {
            val st = State(openRunId = e.runId.value)
            Translation(listOf(obj(AguiEventTypes.RUN_STARTED) {
                put("threadId", e.sessionId)
                put("runId", e.runId.value)
            }), st)
        }
        is KernelEvent.TextDelta -> withOpenRun(state) { runId ->
            if (!state.msgOpen) {
                val messageId = "$runId/text"
                Translation(
                    listOf(
                        obj(AguiEventTypes.TEXT_MESSAGE_START) { put("threadId", e.sessionId); put("messageId", messageId) },
                        obj(AguiEventTypes.TEXT_MESSAGE_CONTENT) { put("messageId", messageId); put("delta", e.text) },
                    ),
                    state.copy(msgOpen = true),
                )
            } else {
                Translation(
                    listOf(obj(AguiEventTypes.TEXT_MESSAGE_CONTENT) {
                        put("messageId", "$runId/text"); put("delta", e.text)
                    }),
                    state,
                )
            }
        }
        is KernelEvent.ThinkingDelta -> withOpenRun(state) { runId ->
            if (!state.reasoningOpen) {
                val messageId = "$runId/reasoning"
                Translation(
                    listOf(
                        obj(AguiEventTypes.REASONING_START) { put("threadId", e.sessionId); put("messageId", messageId) },
                        obj(AguiEventTypes.REASONING_CONTENT) { put("messageId", messageId); put("delta", e.text) },
                    ),
                    state.copy(reasoningOpen = true),
                )
            } else {
                Translation(
                    listOf(obj(AguiEventTypes.REASONING_CONTENT) {
                        put("messageId", "$runId/reasoning"); put("delta", e.text)
                    }),
                    state,
                )
            }
        }
        is KernelEvent.ToolCallStarted -> withOpenRun(state) { runId ->
            val toolCallId = "$runId/tool/${e.name}"
            Translation(
                listOf(
                    obj(AguiEventTypes.TOOL_CALL_START) {
                        put("threadId", e.sessionId); put("toolCallId", toolCallId); put("toolCallName", e.name)
                    },
                    obj(AguiEventTypes.TOOL_CALL_ARGS) { put("toolCallId", toolCallId); put("delta", e.arguments) },
                    obj(AguiEventTypes.TOOL_CALL_END) { put("toolCallId", toolCallId) },
                ),
                state,
            )
        }
        is KernelEvent.ToolCallResult -> withOpenRun(state) { runId ->
            Translation(
                listOf(obj(AguiEventTypes.TOOL_CALL_RESULT) {
                    put("threadId", e.sessionId)
                    put("toolCallId", "$runId/tool/${e.name}")
                    put("content", e.result)
                    if (e.isError) put("isError", true)
                }),
                state,
            )
        }
        is KernelEvent.TurnFailed -> Translation(
            listOf(obj(AguiEventTypes.RUN_ERROR) { put("threadId", e.sessionId); put("message", e.message) }),
            state.copy(seenRunError = true),
        )
        is KernelEvent.TurnEnded -> turnEnd(e, state)
        is KernelEvent.StepStarted -> withOpenRun(state) { _ ->
            Translation(
                listOf(obj(AguiEventTypes.STEP_STARTED) { put("step", e.step) }),
                state,
            )
        }
        is KernelEvent.StepEnded -> withOpenRun(state) { _ ->
            Translation(
                listOf(obj(AguiEventTypes.STEP_FINISHED) { put("step", e.step) }),
                state,
            )
        }
        // 不映射的内核事实（D6/D8）：parts/snapshot、live/stats、node/*、activity/*、model/changed——状态不动。
        is KernelEvent.PartsSnapshot, is KernelEvent.PartDeltas, is KernelEvent.LiveStats, is KernelEvent.NodeStarted,
        is KernelEvent.NodeEnded, is KernelEvent.ActivityStarted, is KernelEvent.ActivityEnded,
        is KernelEvent.HookExecuted, is KernelEvent.ModelChanged, is KernelEvent.OutputReady,
        -> Translation(emptyList(), state)
    }

    // run 终局：先合成收尾括号（msg/reasoning），再发终结事件；整体清账。
    private fun turnEnd(e: KernelEvent.TurnEnded, state: State): Translation {
        val runId = state.openRunId ?: return Translation(emptyList(), state) // 无头终局（排队摘除）= 丢弃
        val closing = buildList {
            if (state.msgOpen) add(obj(AguiEventTypes.TEXT_MESSAGE_END) { put("messageId", "$runId/text") })
            if (state.reasoningOpen) add(obj(AguiEventTypes.REASONING_END) { put("messageId", "$runId/reasoning") })
        }
        val terminal: JsonObject? = when (e.reason) {
            "completed" -> buildJsonObject {
                put("type", AguiEventTypes.RUN_FINISHED)
                put("threadId", e.sessionId); put("runId", e.runId.value)
                e.usage?.let { put("usage", usageJson(it)) }
            }
            "aborted" -> buildJsonObject {
                put("type", AguiEventTypes.RUN_FINISHED)
                put("threadId", e.sessionId); put("runId", e.runId.value)
                put("outcome", AguiEventTypes.OUTCOME_CANCELLED)
                e.usage?.let { put("usage", usageJson(it)) }
            }
            else -> {
                // failed：TurnFailed 已发过 RUN_ERROR → 去重不重发；无前序 RUN_ERROR 的失败才在此补发。
                if (state.seenRunError) null else obj(AguiEventTypes.RUN_ERROR) {
                    put("threadId", e.sessionId); put("message", "turn failed")
                }
            }
        }
        return Translation(closing + listOfNotNull(terminal), State())
    }

    // usage 会计翻译（方案 §3.3，钉死）：input=全 prompt（含缓存命中）、output=全生成；
    // cached 是总数子集；total = input + output（桥内计算，不抄上游）；reasoning 不单列——缺席不编零。
    private fun usageJson(u: com.mine.mio.core.model.TokenUsage): JsonObject = buildJsonObject {
        put("inputTokens", u.promptTokens)
        put("outputTokens", u.completionTokens)
        if (u.cachedTokens > 0) put("cachedInputTokens", u.cachedTokens)
        put("totalTokens", u.promptTokens + u.completionTokens)
    }

    // openRun 为空（热订阅接续 / 无头事实）→ 丢弃，状态原样。
    private inline fun withOpenRun(state: State, block: (String) -> Translation): Translation =
        state.openRunId?.let { block(it) } ?: Translation(emptyList(), state)

    private fun obj(type: String, block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject =
        buildJsonObject {
            put("type", type)
            block()
        }

    // ---- 入向：RunAgentInput（最小形状）→ TurnRequest.Send（方案 D8）----

    // 只认 {"threadId":…, "messages":[{"role":"user","content":"…"}, …]}：取最后一条 user 消息的
    // 文本作为本轮输入（Mio 的 prompt 历史由内核自建，外部历史不采信）；垃圾形状 → null（宽容）。
    fun parseRunInput(json: JsonObject): TurnRequest.Send? = runCatching {
        val threadId = json.getValue("threadId").jsonPrimitive.content
        val messages = json.getValue("messages").jsonArray
        val lastUser = messages.lastOrNull { row ->
            val o = row.jsonObject
            o["role"]?.jsonPrimitive?.content == "user"
        }?.jsonObject ?: return@runCatching null
        val content = lastUser.getValue("content").jsonPrimitive.content
        if (content.isBlank()) return@runCatching null
        TurnRequest.Send(
            sessionId = threadId,
            input = listOf<ChatMessagePart>(ChatMessagePart.Text(content)),
            source = RunSource.EXTERNAL,
        )
    }.getOrNull()
}
