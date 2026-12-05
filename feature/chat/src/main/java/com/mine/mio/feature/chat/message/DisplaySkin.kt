package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.mine.mio.core.contentui.ContentPreparationDispatcher
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.component.PreparedChatContent
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.parts.richtext.PreparedMessage
import com.mine.mio.feature.chat.message.parts.richtext.displayedMessageParts
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

private data class UncachedTailEntry(
    val message: ChatMessage,
    val depth: Int,
    val isLive: Boolean,
)

private data class TailSkinJob(
    val message: ChatMessage,
    val depth: Int,
    val effectiveDepth: Int,
    val isLive: Boolean,
    val missing: Int,
)

private class LastShown {
    var parts: List<ChatMessagePart>? = null
    var raw: List<ChatMessagePart>? = null
    var effectiveDepth: Int = -1
}

private class TailSkinSession {
    val lastShownById = HashMap<String, LastShown>()
    val draftById = HashMap<String, Pair<Int, DisplayRegexDraft>>()
    val computedById = mutableStateOf<Map<String, List<ChatMessagePart>>>(emptyMap())
}

// 加工车间尾部收口（位于 MessageList 之上）：为尚未落入 FinalMarkdownCache 的在飞回复或刚直通的末条
// 统一补齐 PreparedMessage（含正文+思考换肤、助手内联引用、块分组）；绝不把在飞草稿写进 MarkdownParseCache。
@Composable
internal fun rememberPreparedTailBodies(
    shown: PreparedChatContent,
    liveReplyId: String?,
    inputs: MarkdownDisplayInputs,
    sessionKey: String,
): PreparedChatContent {
    val skin = inputs.skin?.takeIf { it.scripts.isNotEmpty() }
    val uncached = remember(shown.messages, shown.bodies, shown.newerCount, liveReplyId, inputs) {
        buildList {
            val last = shown.messages.lastIndex
            for (index in shown.messages.indices) {
                val message = shown.messages[index]
                val depth = last - index + shown.newerCount
                val existing = shown.bodies[message.id]
                if (existing == null || !existing.matches(message, depth, inputs)) {
                    add(UncachedTailEntry(message, depth, isLive = message.id == liveReplyId && shown.newerCount == 0))
                }
            }
        }
    }
    if (uncached.isEmpty()) return shown
    if (skin == null) {
        val plain = remember(uncached, inputs.markdown, inputs.latex) {
            uncached.associate { entry ->
                entry.message.id to PreparedMessage.plain(entry.message, inputs.markdown, inputs.latex, entry.depth)
            }
        }
        return shown.copy(bodies = shown.bodies + plain)
    }
    val scriptsStamp = skin.scriptsStamp
    val macroStamp = inputs.macroStamp
    val state = remember(sessionKey, scriptsStamp, macroStamp) { TailSkinSession() }
    val cachedById = remember(uncached, scriptsStamp, macroStamp) {
        uncached.associate { entry ->
            val effectiveDepth = skin.canonicalDepth(entry.depth)
            entry.message.id to skinnedPartsIfCached(
                entry.message.role, entry.message.parts, effectiveDepth, scriptsStamp, macroStamp, includeThinking = true,
            )
        }
    }
    val jobs = remember(uncached, cachedById, scriptsStamp) {
        uncached.map { entry ->
            val effectiveDepth = skin.canonicalDepth(entry.depth)
            TailSkinJob(
                message = entry.message,
                depth = entry.depth,
                effectiveDepth = effectiveDepth,
                isLive = entry.isLive,
                missing = cachedById.getValue(entry.message.id).missing,
            )
        }
    }
    val latestJobs = rememberUpdatedState(jobs)
    val latestInputs = rememberUpdatedState(inputs)
    val latestVisibleIds = rememberUpdatedState(shown.messages.mapTo(HashSet(shown.messages.size)) { it.id })
    LaunchedEffect(sessionKey, scriptsStamp, macroStamp) {
        snapshotFlow { latestJobs.value }
            .conflate()
            .collect { batch ->
                val currentInputs = latestInputs.value
                val currentSkin = currentInputs.skin ?: return@collect
                var nextComputed: MutableMap<String, List<ChatMessagePart>>? = null
                for (job in batch) {
                    if (job.missing == 0) continue
                    val lastShown = state.lastShownById.getOrPut(job.message.id) { LastShown() }
                    if (lastShown.effectiveDepth == job.effectiveDepth && lastShown.raw == job.message.parts) continue
                    val draftPair = state.draftById[job.message.id]
                    val draft = if (draftPair != null && draftPair.first == job.effectiveDepth) {
                        draftPair.second
                    } else {
                        DisplayRegexDraft().also { state.draftById[job.message.id] = job.effectiveDepth to it }
                    }
                    val built = withContext(ContentPreparationDispatcher) {
                        transformPartsCached(
                            role = job.message.role,
                            parts = job.message.parts,
                            depth = job.depth,
                            scripts = currentSkin.scripts,
                            scriptsStamp = scriptsStamp,
                            macroStamp = macroStamp,
                            macroEvaluator = currentInputs.macro,
                            includeThinking = true,
                            sourceFinished = !job.isLive,
                            draft = draft,
                        )
                    }
                    lastShown.raw = job.message.parts
                    lastShown.parts = built.parts
                    lastShown.effectiveDepth = job.effectiveDepth
                    if (nextComputed == null) nextComputed = state.computedById.value.toMutableMap()
                    nextComputed[job.message.id] = built.parts
                    if (!job.isLive) {
                        currentSkin.recordSettled(
                            job.message.id, job.message.role, job.effectiveDepth, macroStamp, job.message.parts, built.fresh,
                        )
                    }
                }
                val liveIds = latestVisibleIds.value
                state.lastShownById.keys.retainAll(liveIds)
                state.draftById.keys.retainAll(liveIds)
                if (nextComputed != null) {
                    nextComputed.keys.retainAll(liveIds)
                    state.computedById.value = nextComputed
                }
            }
    }
    val computedMap = state.computedById.value
    val additions = LinkedHashMap<String, PreparedMessage>(uncached.size)
    for (entry in uncached) {
        val id = entry.message.id
        val cached = cachedById.getValue(id)
        val effectiveDepth = skin.canonicalDepth(entry.depth)
        val skinnedParts = if (cached.missing == 0) {
            cached.parts
        } else {
            val computed = computedMap[id]
            val lastShown = state.lastShownById[id]
            val keepRaw = lastShown?.raw
            if (computed != null && lastShown?.effectiveDepth == effectiveDepth && keepRaw != null &&
                (keepRaw === entry.message.parts || keepRaw == entry.message.parts || sameSkinnedShape(keepRaw, entry.message.parts))
            ) {
                computed
            } else {
                cached.parts
            }
        }
        val displayed = displayedMessageParts(entry.message.role, skinnedParts, inputs.markdown)
        additions[id] = PreparedMessage(entry.message, displayed, emptyMap(), entry.depth, inputs)
    }
    return shown.copy(bodies = shown.bodies + additions)
}

// 前缀兼容判定（流式续接判据）：同长度 + 前 n-1 个 part 同实例 + 尾 part 纯追加。
internal fun sameSkinnedShape(prev: List<ChatMessagePart>, next: List<ChatMessagePart>): Boolean {
    if (prev.size != next.size || next.isEmpty()) return false
    for (i in 0 until next.size - 1) if (prev[i] !== next[i]) return false
    return tailExtends(prev.last(), next.last())
}

// 尾 part 是否为纯追加：同类型 + 可换肤文本 + 新文本以旧文本为前缀。
private fun tailExtends(prev: ChatMessagePart, next: ChatMessagePart): Boolean {
    if (prev::class != next::class) return false
    val before = prev.skinnableText() ?: return false
    val after = next.skinnableText() ?: return false
    return after.startsWith(before)
}

// 可被显示换肤的文本字段（Text/Thinking 两分支）。
private fun ChatMessagePart.skinnableText(): String? = when (this) {
    is ChatMessagePart.Text -> content
    is ChatMessagePart.Thinking -> content
    else -> null
}
