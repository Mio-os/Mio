package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.network.util.jsonObjectOrNull
import kotlinx.serialization.json.buildJsonObject

// 协议给出终止原因后，只接受该协议声明的成功原因；其余原因不能授权工具执行。
internal fun streamEnd(reason: String?, successfulReasons: Set<String>): ChatStreamEvent? =
    reason?.takeIf(String::isNotEmpty)?.let {
        if (it in successfulReasons) ChatStreamEvent.Done() else incompleteStream(it)
    }

internal fun incompleteStream(reason: String) = ChatStreamEvent.Failed("生成未完成（$reason）")

// 仅在成功终态后调用；整批参数校验通过才允许发出任何 ToolCalls。
internal fun completedToolCalls(accumulated: Map<Int, ToolCallAcc>): Result<List<ToolCall>> = runCatching {
    accumulated.mapNotNull { (index, acc) ->
        val name = acc.name.orEmpty()
        if (name.isBlank()) return@mapNotNull null
        val raw = acc.arguments.toString()
        val arguments = if (raw.isBlank()) buildJsonObject { } else {
            requireNotNull(runCatching { streamJson.parseToJsonElement(raw).jsonObjectOrNull }.getOrNull()) {
                "工具调用「$name」参数 JSON 不完整或格式错误"
            }
        }
        ToolCall(acc.id ?: "call_$index", name, arguments, acc.thoughtSignature)
    }
}
