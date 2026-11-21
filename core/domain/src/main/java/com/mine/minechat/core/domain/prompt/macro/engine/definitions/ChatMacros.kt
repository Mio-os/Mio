package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroEnvMessage
import com.mine.minechat.core.domain.prompt.macro.engine.MacroExecutionContext
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry

// 聊天记录宏 —— ST chat-macros.js 移植；数据源为 MacroEnv.messages 注入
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

    // 桩 ''（§10.6）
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

// ST getLastMessageId：倒序扫描，可跳过生成中消息，filter 命中返回下标，无 → null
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

// 取指定下标消息文本；mid 为 null → ''
private fun messageAt(ctx: MacroExecutionContext, mid: Int?): String {
    if (mid == null) return ""
    return ctx.env.messages[mid].mes
}
