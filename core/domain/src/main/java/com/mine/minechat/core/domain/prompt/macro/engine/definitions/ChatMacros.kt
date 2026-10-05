package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroEnvMessage
import com.mine.minechat.core.domain.prompt.macro.engine.MacroExecutionContext
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry

/**
 * 聊天记录宏 —— ST `definitions/chat-macros.js` 移植（方案 §3/D9=B）。
 *
 * 数据源：ST 读全局 chat 数组；此处 MacroEnv.messages 注入（golden harness 预置，
 * 阶段 6 门面接线消息树）。`message.swipes &&` 的 JS truthy 语义逐字节保留：
 * 空数组为真、swipe_id 为 undefined（非 number）时比较为假（可空建模见 MacroEnvMessage）。
 * firstIncludedMessageId（chat_metadata.lastInContextMessageId 上下文跟踪）/
 * firstDisplayedMessageId（DOM 查询 #chat .mes[mesid]）= §10.6 桩 ''。
 */
internal fun registerChatMacros(registry: MacroRegistry) {

    // {{lastMessage}}
    registry.registerMacro("lastMessage", MacroDefinitionOptions(
        handler = { ctx -> messageAt(ctx, getLastMessageId(ctx.env.messages)) },
    ))

    // {{lastMessageId}} —— String(mid ?? '')
    registry.registerMacro("lastMessageId", MacroDefinitionOptions(
        handler = { ctx -> getLastMessageId(ctx.env.messages)?.toString() ?: "" },
    ))

    // {{lastUserMessage}} —— filter: is_user && !is_system
    registry.registerMacro("lastUserMessage", MacroDefinitionOptions(
        handler = { ctx -> messageAt(ctx, getLastMessageId(ctx.env.messages, filter = { it.isUser && !it.isSystem })) },
    ))

    // {{lastCharMessage}} —— filter: !is_user && !is_system
    registry.registerMacro("lastCharMessage", MacroDefinitionOptions(
        handler = { ctx -> messageAt(ctx, getLastMessageId(ctx.env.messages, filter = { !it.isUser && !it.isSystem })) },
    ))

    // 桩 ''（§10.6，见文件头）
    registry.registerMacro("firstIncludedMessageId", MacroDefinitionOptions(handler = { "" }))
    registry.registerMacro("firstDisplayedMessageId", MacroDefinitionOptions(handler = { "" }))

    // {{lastSwipeId}} —— swipes.length（exclude=false；非数组 → ''）
    registry.registerMacro("lastSwipeId", MacroDefinitionOptions(
        handler = { ctx ->
            val mid = getLastMessageId(ctx.env.messages, excludeSwipeInProgress = false)
            if (mid == null) "" else ctx.env.messages[mid].swipes?.size?.toString() ?: ""
        },
    ))

    // {{currentSwipeId}} —— swipe_id + 1（exclude=false；非 number → ''）
    registry.registerMacro("currentSwipeId", MacroDefinitionOptions(
        handler = { ctx ->
            val mid = getLastMessageId(ctx.env.messages, excludeSwipeInProgress = false)
            if (mid == null) "" else ctx.env.messages[mid].swipeId?.let { (it + 1).toString() } ?: ""
        },
    ))

    // {{allChatRange}} —— '0-N'（空聊天 → ''）
    registry.registerMacro("allChatRange", MacroDefinitionOptions(
        handler = { ctx ->
            val messages = ctx.env.messages
            if (messages.isEmpty()) "" else "0-${messages.size - 1}"
        },
    ))
}

/**
 * ST getLastMessageId：倒序扫描；exclude_swipe_in_propress 时跳过「swipe 生成中」消息
 * （swipes 存在且 swipe_id ≥ swipes.length）；filter 命中（或无 filter）→ 返回下标；无 → null。
 */
private fun getLastMessageId(
    messages: List<MacroEnvMessage>,
    excludeSwipeInProgress: Boolean = true,
    filter: ((MacroEnvMessage) -> Boolean)? = null,
): Int? {
    if (messages.isEmpty()) return null
    for (i in messages.indices.reversed()) {
        val message = messages[i]
        if (excludeSwipeInProgress && message.swipes != null && message.swipeId != null &&
            message.swipeId >= message.swipes.size
        ) {
            continue
        }
        if (filter == null || filter(message)) return i
    }
    return null
}

/** ST `typeof mid === 'number' ? (chat[mid]?.mes ?? '') : ''`（mid 出自本数组下标，恒在界内）。 */
private fun messageAt(ctx: MacroExecutionContext, mid: Int?): String {
    if (mid == null) return ""
    return ctx.env.messages[mid].mes
}
