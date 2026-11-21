package com.mine.minechat.feature.chat

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

// A2UI 卡片交互总线（M2，方案档案 D7 收口）：渲染面按钮点击 → 进程级单例总线 → ChatScreen 挂载点消费成
// 程序化一轮。提问卡 QuestionBus 同款拓扑——避免 onAction 回调穿五层渲染树（Screen→List→Items→Bubble→Parts）。
internal class A2uiActionBus {
    private val _actions = MutableSharedFlow<A2uiActionEvent>(extraBufferCapacity = 16)
    val actions: SharedFlow<A2uiActionEvent> = _actions

    /** 渲染面拦截器在点击现场投递；tryEmit 满则丢（点击是用户可重试动作，不排队不阻塞） */
    fun post(event: A2uiActionEvent) {
        _actions.tryEmit(event)
    }
}

// 一次卡片交互事件：name/context = 模型在 Button action 里声明的原值（点击现场解析值）
internal data class A2uiActionEvent(
    val eventName: String,
    val context: Map<String, Any?>,
    val surfaceId: String,
    val componentId: String,
)

// action → 用户消息文本（模型可读格式；GenUiInstructions 教模型认识这个格式——见该文件 action 规则）
internal fun A2uiActionEvent.toUserText(): String =
    "[a2ui-action] " + jsonOf(mapOf("name" to eventName, "context" to context))

// Map/List/原语 → JSON 串（context 是渲染器解析后的 Any? 树，无 kotlinx Element 可走——手写小发射器）
private fun jsonOf(value: Any?): String = when (value) {
    null -> "null"
    is String -> jsonString(value)
    is Boolean -> value.toString()
    is Int, is Long, is Float, is Double -> value.toString()
    is Map<*, *> -> value.entries.joinToString(",", "{", "}") { jsonString(it.key.toString()) + ":" + jsonOf(it.value) }
    is List<*> -> value.joinToString(",", "[", "]") { jsonOf(it) }
    else -> jsonString(value.toString())
}

private fun jsonString(text: String): String = buildString {
    append('"')
    for (c in text) {
        when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '\b' -> append("\\b")
            else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
        }
    }
    append('"')
}
