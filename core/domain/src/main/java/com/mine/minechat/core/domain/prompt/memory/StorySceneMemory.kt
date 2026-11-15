package com.mine.minechat.core.domain.prompt.memory

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

object StorySceneMemory {
    const val TOOL = "memory_scene"
    const val RECEIPT = "场景变化已登记，随本版正文成功落库生效。"

    @Serializable
    data class Scene(val event: String, val evidence: String, val changes: List<Change>)

    @Serializable
    data class Change(val subject: String, val field: String, val value: String)

    fun decode(arguments: String): Scene? = runCatching { Json.decodeFromString<Scene>(arguments) }
        .getOrNull()?.takeIf { scene ->
            scene.event.isNotBlank() && scene.event.length <= 500 &&
                scene.evidence.isNotBlank() && scene.evidence.length <= 240 && scene.changes.size <= 24 &&
                scene.changes.all { change ->
                    change.subject.isNotBlank() && change.subject.length <= 80 &&
                        change.field.isNotBlank() && change.field.length <= 80 && change.value.length <= 300
                }
        }

    fun isSubmission(part: ChatMessagePart): Boolean = part is ChatMessagePart.Tool && part.name == TOOL

    fun forPersistence(parts: List<ChatMessagePart>, completed: Boolean): List<ChatMessagePart> {
        if (parts.none(::isSubmission)) return parts
        if (!completed) return parts.filterNot(::isSubmission)
        val prose = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content }
        val accepted = mutableSetOf<Pair<String, String>>()
        return parts.filter { part ->
            !isSubmission(part) || scene(part)?.let { it.evidence in prose && accepted.add(it.event to it.evidence) } == true
        }
    }

    // The caller supplies the exact request ancestry, including pre-compaction messages.
    fun context(history: List<ChatMessage>, focus: String): String {
        val events = history.flatMap { message ->
            message.parts.mapNotNull { part -> scene(part)?.let { message.id to it } }
        }
        if (events.isEmpty()) return "当前分支尚无已登记的场景。"
        val state = linkedMapOf<Pair<String, String>, String>()
        for ((_, scene) in events) for (change in scene.changes) {
            val key = change.subject.trim() to change.field.trim()
            state.remove(key)
            state[key] = change.value
        }
        val subjects = state.keys.map { it.first }.toSet().filter { focus.contains(it) }.toSet()
        val relevant = events.filter { (_, scene) ->
            scene.changes.any { it.subject.trim() in subjects } || subjects.any { it in scene.event }
        }.takeLast(20)
        val states = state.entries.toList().asReversed().sortedBy { it.key.first !in subjects }.take(80)
        val priority = (relevant.asReversed() + events.takeLast(18).asReversed()).distinct()
        val recalled = budgeted(priority, 5800) { (id, scene) -> "$id ${scene.event} ${scene.evidence}" }.toSet()
        return buildString {
            appendLine("【当前分支状态】")
            budgeted(states, 3800) { (key, value) -> "${key.first} · ${key.second} = $value" }.forEach { (key, value) ->
                appendLine("${key.first} · ${key.second} = $value")
            }
            appendLine("【相关经历与正文出处】")
            events.asSequence().filter { it in recalled }.forEach { (id, scene) ->
                appendLine("[$id] ${scene.event}（原文：${scene.evidence}）")
            }
        }
    }

    private fun <T> budgeted(items: List<T>, maxChars: Int, line: (T) -> String): List<T> {
        var remaining = maxChars
        return items.takeWhile { item ->
            remaining -= line(item).length + 8
            remaining >= 0
        }
    }

    private fun scene(part: ChatMessagePart): Scene? = (part as? ChatMessagePart.Tool)
        ?.takeIf { it.name == TOOL && !it.running && it.content == RECEIPT }
        ?.let { decode(it.arguments) }
}
