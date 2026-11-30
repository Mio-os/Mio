package com.mine.mio.core.domain.tool

import com.mine.mio.core.model.cache.SynchronizedLruCache
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// 重复调用熔断策略配置：支持经 HarnessManifest.withConfig(DOOM_LOOP, ...) 按宿主/预设调参。
data class DoomLoopGuardConfig(
    val softRemindAt: Int = DoomLoopGuardHook.DEFAULT_SOFT_REMIND_AT,
    val hardRemindAt: Int = DoomLoopGuardHook.DEFAULT_HARD_REMIND_AT,
    val blockAt: Int = DoomLoopGuardHook.DEFAULT_BLOCK_AT,
    val maxTrackedScopes: Int = 128,
)

// 内置重复工具调用（Doom-Loop）熔断守卫：按 runId / replyId / sessionId 隔离跟踪连续相同 (工具名 + 规范化入参) 次数。
// 渐进策略：第 3 次温和提醒，第 5 次点名强提醒，第 8 次硬阻断（DOOM_LOOP）；切换工具或修改任一参数即重置计数。
class DoomLoopGuardHook(
    private val softRemindAt: Int = DEFAULT_SOFT_REMIND_AT,
    private val hardRemindAt: Int = DEFAULT_HARD_REMIND_AT,
    private val blockAt: Int = DEFAULT_BLOCK_AT,
    maxTrackedScopes: Int = DEFAULT_MAX_SCOPES,
) : AgentHook {

    constructor(config: DoomLoopGuardConfig) : this(
        softRemindAt = config.softRemindAt,
        hardRemindAt = config.hardRemindAt,
        blockAt = config.blockAt,
        maxTrackedScopes = config.maxTrackedScopes,
    )

    private data class StreakState(
        val signature: String,
        val count: Int,
    )

    private val lock = Any()
    private val streaks = SynchronizedLruCache<String, StreakState>(maxTrackedScopes)

    override suspend fun onToolPreExecute(call: ToolCallContext): ToolGateDecision? {
        val scopeKey = call.runId?.takeIf(String::isNotBlank)
            ?: call.replyId?.takeIf(String::isNotBlank)
            ?: call.sessionId.takeIf(String::isNotBlank)
            ?: return null
        val canonicalArgs = canonicalJson(call.arguments)
        val signature = "${call.name}\u0000$canonicalArgs"
        val streak = synchronized(lock) {
            val prev = streaks.get(scopeKey)
            val nextCount = if (prev != null && prev.signature == signature) prev.count + 1 else 1
            streaks.put(scopeKey, StreakState(signature, nextCount))
            nextCount
        }
        return when {
            streak >= blockAt -> ToolGateDecision.Deny(
                "DOOM_LOOP: 连续 $streak 次以完全相同参数重复调用工具 '${call.name}'，已自动熔断。请改用其他参数或策略，或直接汇报当前进展。",
            )
            streak == hardRemindAt -> ToolGateDecision.Modify(
                additionalContexts = listOf(
                    "重复调用警告：你已连续 $streak 次以完全相同的参数调用 '${call.name}'（参数摘要：${preview(canonicalArgs)}）。" +
                        "请停止原地重试，检查先前结果原因并调整参数、切换工具或向用户说明阻塞点。",
                ),
            )
            streak == softRemindAt -> ToolGateDecision.Modify(
                additionalContexts = listOf(
                    "提示：你已连续 $streak 次以相同参数调用 '${call.name}'。如果输出未产生新进展，请尝试调整参数或换一种思路。",
                ),
            )
            else -> null
        }
    }

    fun reset() {
        synchronized(lock) { streaks.clear() }
    }

    companion object {
        const val HOOK_ID = "builtin.doom_loop_guard"
        const val DEFAULT_SOFT_REMIND_AT = 3
        const val DEFAULT_HARD_REMIND_AT = 5
        const val DEFAULT_BLOCK_AT = 8
        private const val DEFAULT_MAX_SCOPES = 128
        private const val ARGS_PREVIEW_CHARS = 240

        // 键序无关的稳定序列化：确保 {"a":1,"b":2} 与 {"b":2,"a":1} 命中同一签名。
        internal fun canonicalJson(element: JsonElement): String = buildString {
            appendCanonical(element)
        }

        private fun StringBuilder.appendCanonical(element: JsonElement) {
            when (element) {
                is JsonObject -> {
                    append('{')
                    val keys = element.keys.sorted()
                    keys.forEachIndexed { idx, key ->
                        if (idx > 0) append(',')
                        append(JsonPrimitive(key).toString())
                        append(':')
                        appendCanonical(element.getValue(key))
                    }
                    append('}')
                }
                is JsonArray -> {
                    append('[')
                    element.forEachIndexed { idx, item ->
                        if (idx > 0) append(',')
                        appendCanonical(item)
                    }
                    append(']')
                }
                is JsonPrimitive -> append(element.toString())
            }
        }

        private fun preview(text: String): String =
            if (text.length <= ARGS_PREVIEW_CHARS) text else text.take(ARGS_PREVIEW_CHARS) + "…"
    }
}
