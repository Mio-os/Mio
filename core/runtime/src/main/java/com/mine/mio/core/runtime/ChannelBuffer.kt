package com.mine.mio.core.runtime

import com.mine.mio.core.domain.tool.ChannelChatType
import com.mine.mio.core.domain.tool.ChannelGroupTrigger
import com.mine.mio.core.domain.tool.ChannelInboundMessage
import com.mine.mio.core.domain.tool.ChannelPluginDescriptor
import com.mine.mio.core.domain.tool.ChannelScope

// 宿主私有通道预处理（插件不可见）：
// 1) 按 (pluginId, chatId, messageId) 去重；
// 2) 群聊/话题未命中触发闸时写入环形旁路缓冲（不写主会话、不醒模型）；
// 3) 命中触发后一次性取出缓冲拼成前置背景 + 当前触发消息，并按隔离粒度算出确定性 SessionKey。
class ChannelBuffer(
    private val maxDedupPerPlugin: Int = 512,
) {
    private val lock = Any()
    private val seenIds = mutableMapOf<String, LinkedHashSet<String>>()
    private val pendingGroups = mutableMapOf<String, ArrayDeque<BufferedLine>>()

    data class BufferedLine(
        val sender: String,
        val text: String,
    )

    data class TriggeredTurn(
        val sessionKey: String,
        val promptText: String,
        val images: List<String>,
        val message: ChannelInboundMessage,
    )

    fun ingest(descriptor: ChannelPluginDescriptor, msg: ChannelInboundMessage): TriggeredTurn? = synchronized(lock) {
        if (msg.chatId.isBlank()) return null
        if (isDuplicateLocked(descriptor.pluginId, msg)) return null

        val sessionKey = computeSessionKey(descriptor.pluginId, descriptor.defaultScope, msg)
        val sender = msg.senderName.ifBlank { msg.senderId.ifBlank { "用户" } }

        // 私聊：直接唤醒模型，不走群聊旁路缓冲。
        if (msg.chatType == ChannelChatType.DM) {
            val content = msg.text.trim()
            if (content.isEmpty() && msg.images.isEmpty()) return null
            return TriggeredTurn(
                sessionKey = sessionKey,
                promptText = content,
                images = msg.images,
                message = msg,
            )
        }

        // 群聊 / 群话题：先过触发闸；未命中仅入旁路缓冲。
        val triggered = shouldTriggerGroup(descriptor, msg)
        val bufKey = groupBufferKey(descriptor.pluginId, msg)
        if (!triggered) {
            if (descriptor.historyLimit > 0 && msg.text.isNotBlank()) {
                val queue = pendingGroups.getOrPut(bufKey) { ArrayDeque() }
                while (queue.size >= descriptor.historyLimit) queue.removeFirst()
                queue.addLast(BufferedLine(sender = sender, text = msg.text.trim()))
            }
            return null
        }

        val backlog = pendingGroups.remove(bufKey)?.toList().orEmpty()
        val prompt = buildGroupPrompt(backlog, sender, msg.text.trim())
        if (prompt.isBlank() && msg.images.isEmpty()) return null
        return TriggeredTurn(
            sessionKey = sessionKey,
            promptText = prompt,
            images = msg.images,
            message = msg,
        )
    }

    fun clearChat(pluginId: String, chatId: String, threadId: String? = null) = synchronized(lock) {
        val thread = threadId?.takeIf { it.isNotBlank() }
        val key = if (thread != null) "$pluginId:$chatId:$thread" else "$pluginId:$chatId"
        pendingGroups.remove(key)
    }

    fun clearPlugin(pluginId: String) = synchronized(lock) {
        seenIds.remove(pluginId)
        val prefix = "$pluginId:"
        pendingGroups.keys.removeAll { it.startsWith(prefix) }
    }

    private fun isDuplicateLocked(pluginId: String, msg: ChannelInboundMessage): Boolean {
        val mid = msg.messageId?.trim().orEmpty()
        if (mid.isEmpty()) return false
        val dedupKey = "${msg.chatId}:$mid"
        val set = seenIds.getOrPut(pluginId) { LinkedHashSet() }
        if (!set.add(dedupKey)) return true
        if (set.size > maxDedupPerPlugin) {
            val iter = set.iterator()
            if (iter.hasNext()) {
                iter.next()
                iter.remove()
            }
        }
        return false
    }

    private fun shouldTriggerGroup(descriptor: ChannelPluginDescriptor, msg: ChannelInboundMessage): Boolean {
        if (descriptor.defaultGroupTrigger == ChannelGroupTrigger.ALWAYS) return true
        if (msg.mentioned || msg.replyToBot) return true
        if (descriptor.keywords.isNotEmpty() && msg.text.isNotBlank()) {
            return descriptor.keywords.any { kw -> kw.isNotBlank() && msg.text.contains(kw, ignoreCase = true) }
        }
        return false
    }

    private fun groupBufferKey(pluginId: String, msg: ChannelInboundMessage): String {
        val thread = msg.threadId?.takeIf { it.isNotBlank() }
        return if (thread != null) "$pluginId:${msg.chatId}:$thread" else "$pluginId:${msg.chatId}"
    }

    private fun buildGroupPrompt(backlog: List<BufferedLine>, sender: String, currentText: String): String {
        val currentLine = if (currentText.isNotEmpty()) "[$sender]: $currentText" else "[$sender] 发送了媒体附件"
        if (backlog.isEmpty()) return currentLine
        return buildString {
            appendLine("[自上次回复以来的群聊背景]")
            backlog.forEach { appendLine("[${it.sender}]: ${it.text}") }
            appendLine()
            appendLine("[当前触发消息]")
            append(currentLine)
        }
    }

    companion object {
        fun computeSessionKey(pluginId: String, scope: ChannelScope, msg: ChannelInboundMessage): String {
            val typeTag = msg.chatType.name.lowercase()
            return when (scope) {
                ChannelScope.SHARED -> "plugin:$pluginId:shared"
                ChannelScope.PER_CHAT -> "plugin:$pluginId:$typeTag:${msg.chatId}"
                ChannelScope.PER_THREAD -> {
                    val thread = msg.threadId?.takeIf { it.isNotBlank() }
                    if (thread != null) "plugin:$pluginId:$typeTag:${msg.chatId}:thread:$thread"
                    else "plugin:$pluginId:$typeTag:${msg.chatId}"
                }
                ChannelScope.PER_USER -> {
                    val user = msg.senderId.ifBlank { "anon" }
                    "plugin:$pluginId:$typeTag:${msg.chatId}:user:$user"
                }
            }
        }
    }
}
