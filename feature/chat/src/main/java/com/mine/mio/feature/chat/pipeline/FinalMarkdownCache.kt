package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.contentui.cache.FinalMarkdownCodec
import com.mine.mio.core.contentui.cache.FinalMarkdownDiskStore
import com.mine.mio.core.contentui.cache.FinalMarkdownKey
import com.mine.mio.core.contentui.cache.FinalMarkdownMaxEntry
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.MarkdownParseCache
import com.mine.mio.core.contentui.render.loadMarkdownArtifact
import com.mine.mio.core.contentui.render.prepareTerminalMarkdownIfCurrent
import androidx.compose.runtime.Immutable
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.feature.chat.message.parts.a2ui.expandA2uiBlocks
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.feature.chat.message.parts.a2ui.expandA2uiBlocks
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

internal data class MarkdownDisplayInputs(
    val latex: Boolean,
    val skin: DisplaySkinHandle?,
    val macro: DisplayMacroEvaluator?,
    val macroStamp: String = macro?.contextStamp.orEmpty(),
    val markdown: Boolean = true,
) {
    fun sameRenderKey(other: MarkdownDisplayInputs): Boolean {
        if (markdown != other.markdown) return false
        if (markdown && latex != other.latex) return false
        val stamp = skin?.takeIf { it.scripts.isNotEmpty() }?.scriptsStamp
        val otherStamp = other.skin?.takeIf { it.scripts.isNotEmpty() }?.scriptsStamp
        if (stamp != otherStamp) return false
        return stamp == null || macroStamp == other.macroStamp
    }
}

// 统一内容加工成品（位于纯展示 UI 之上）：已含正文+思考的显示正则换肤、助手内联引用改写、
// 块分组与可选 Markdown AST 编译产物；展示层只消费本对象，不再自行跑正则或做二次拼装。
@Immutable
internal class PreparedMessage(
    val message: ChatMessage,
    val parts: List<ChatMessagePart>,
    val artifacts: Map<Int, MarkdownArtifact>,
    val depth: Int,
    inputs: MarkdownDisplayInputs,
) {
    internal val markdownEnabled = inputs.markdown
    private val latexEnabled = inputs.latex
    private val scriptsStamp = inputs.skin?.takeIf { it.scripts.isNotEmpty() }?.scriptsStamp
    private val effectiveDepth = inputs.skin?.canonicalDepth(depth) ?: depth
    private val macroStamp = inputs.macroStamp.takeIf { scriptsStamp != null }

    fun matches(current: ChatMessage, currentDepth: Int, display: MarkdownDisplayInputs): Boolean =
        message.role == current.role && message.parts == current.parts &&
            markdownEnabled == display.markdown &&
            (!markdownEnabled || latexEnabled == display.latex) &&
            scriptsStamp == display.skin?.takeIf { it.scripts.isNotEmpty() }?.scriptsStamp &&
            (scriptsStamp == null ||
                effectiveDepth == (display.skin?.canonicalDepth(currentDepth) ?: currentDepth) &&
                macroStamp == display.macroStamp)

    fun matchesDisplay(current: ChatMessage, markdown: Boolean): Boolean =
        message.role == current.role && message.parts == current.parts && markdownEnabled == markdown

    val blocks = parts.groupMessageParts()

    fun artifact(part: Int?, text: String, latex: Boolean): MarkdownArtifact? {
        if (!markdownEnabled || latex != latexEnabled) return null
        val index = part ?: artifacts.keys.firstOrNull { parts[it].markdownSource() == text } ?: return null
        return artifacts[index]?.takeIf { parts[index].markdownSource() == text }
    }

    companion object {
        fun plain(
            message: ChatMessage,
            markdownEnabled: Boolean = true,
            latexEnabled: Boolean = true,
            depth: Int = 0,
        ): PreparedMessage = PreparedMessage(
            message = message,
            parts = displayedMessageParts(message.role, message.parts, markdownEnabled),
            artifacts = emptyMap(),
            depth = depth,
            inputs = MarkdownDisplayInputs(
                latex = latexEnabled,
                skin = null,
                macro = null,
                markdown = markdownEnabled,
            ),
        )
    }
}

internal fun displayedMessageParts(
    role: ChatRole,
    skinnedParts: List<ChatMessagePart>,
    markdownEnabled: Boolean,
): List<ChatMessagePart> {
    if (role != ChatRole.Assistant) return skinnedParts
    val expanded = skinnedParts.expandA2uiBlocks()
    return if (markdownEnabled) expanded.withInlineSearchCitations() else expanded
}

internal class FinalMarkdownCache(private val disk: FinalMarkdownDiskStore) {
    private data class Write(val key: FinalMarkdownKey, val artifact: MarkdownArtifact, val session: String)
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<Write>(capacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val displayBySession = ConcurrentHashMap<String, MarkdownDisplayInputs>()
    private val prepareDispatcher = Dispatchers.Default.limitedParallelism(2)

    init {
        writer.launch {
            for (entry in queue) {
                if (disk.contains(entry.key)) continue
                val bytes = FinalMarkdownCodec.encode(entry.artifact, FinalMarkdownMaxEntry) ?: continue
                if (disk.write(entry.key, bytes)) reportDiskUsage(entry.session, "write", bytes.size)
            }
        }
    }

    fun show(session: String, inputs: MarkdownDisplayInputs) {
        displayBySession[session] = inputs
        writer.launch { disk.prefer(FinalMarkdownKey.sessionId(session)) }
    }

    fun hide(session: String, inputs: MarkdownDisplayInputs) {
        displayBySession.remove(session, inputs)
    }

    /** 切换远端节点时清掉跨节点会话显示参数映射（L0 磁盘快照按内容哈希隔离不受影响）。 */
    fun clearOnNodeSwitch() {
        displayBySession.clear()
    }

    suspend fun warm(session: String, messages: List<ChatMessage>, depths: (Int) -> Int) {
        val inputs = displayBySession[session] ?: return
        messages.forEachIndexed { index, message -> prepare(session, message, depths(index), inputs) }
    }

    suspend fun warmWith(
        session: String,
        messages: List<ChatMessage>,
        indices: Iterable<Int>,
        inputs: MarkdownDisplayInputs,
        newerCount: Int = 0,
    ) {
        for (index in indices) {
            val message = messages.getOrNull(index) ?: continue
            prepare(session, message, messages.lastIndex - index + newerCount, inputs)
        }
    }

    fun complete(session: String, replyId: String, parts: List<ChatMessagePart>, latex: Boolean) {
        writer.launch {
            val inputs = displayBySession[session] ?: MarkdownDisplayInputs(latex, null, null)
            prepare(session, ChatMessage(replyId, ChatRole.Assistant, parts), depth = 0, inputs = inputs)
        }
    }

    // 统一第二代预热入口（含新聊天虚拟开场白）：走同一解析 + .mdpack 磁盘缓存链路，彻底取代第一代 MarkdownPreheat。
    suspend fun warmSession(session: String, messages: List<ChatMessage>, latex: Boolean) {
        if (messages.isEmpty()) return
        val inputs = displayBySession[session] ?: MarkdownDisplayInputs(latex, null, null)
        warmWith(session, messages, messages.indices, inputs)
    }

    fun warmSessionAsync(session: String, messages: List<ChatMessage>, latex: Boolean) {
        if (messages.isEmpty()) return
        writer.launch { warmSession(session, messages, latex) }
    }

    suspend fun prepare(
        session: String,
        message: ChatMessage,
        depth: Int,
        inputs: MarkdownDisplayInputs,
    ): PreparedMessage = withContext(prepareDispatcher) {
        val skin = inputs.skin
        val transformed = if (skin == null || skin.scripts.isEmpty()) null else transformPartsCached(
            message.role, message.parts, depth, skin.scripts, skin.scriptsStamp, inputs.macroStamp,
            inputs.macro, includeThinking = true,
        )
        val skinned = transformed?.parts ?: message.parts
        if (transformed != null && skin != null) {
            skin.recordSettled(message.id, message.role, skin.canonicalDepth(depth), inputs.macroStamp, message.parts, transformed.fresh)
        }
        val displayed = displayedMessageParts(message.role, skinned, inputs.markdown)
        val artifacts = if (!inputs.markdown) emptyMap() else {
            val contentKeys = com.mine.mio.feature.chat.pipeline.contentDocumentKeys(message.id, displayed)
            buildMap {
                displayed.forEachIndexed { index, part ->
                    val text = part.markdownSource()?.takeIf(String::isNotBlank) ?: return@forEachIndexed
                    val cacheable = transformed?.fresh?.none { it.index == index && !it.cacheable } != false
                    val artifact = loadFinal(session, message.id, index, contentKeys[index], text, inputs.latex, cacheable)
                    put(index, artifact)
                }
            }
        }
        PreparedMessage(message, displayed, artifacts, depth, inputs)
    }

    private suspend fun loadFinal(
        session: String,
        message: String,
        part: Int,
        contentKey: String,
        text: String,
        latex: Boolean,
        persist: Boolean,
    ): MarkdownArtifact {
        val cached = MarkdownParseCache.get(text, latex) ?: prepareTerminalMarkdownIfCurrent(contentKey, text, latex)
            ?.also { MarkdownParseCache.put(text, latex, it) }
        if (!persist || session.isBlank()) return cached ?: loadMarkdownArtifact(text, latex)
        val key = FinalMarkdownKey.of(session, message, part, latex, text)
        if (cached != null) {
            queue.trySend(Write(key, cached, session))
            return cached
        }
        val bytes = withContext(Dispatchers.IO) { disk.read(key) }
        val restored = bytes?.let(FinalMarkdownCodec::decode)
        if (restored != null) {
            MarkdownParseCache.put(text, latex, restored)
            if (ProbeGate.scrollTraceOn) {
                MineLog.w("ChatScroll", "markdown hit sid=${session.takeLast(6)} msg=${message.takeLast(6)} bytes=${bytes.size}")
            }
            return restored
        }
        if (bytes != null) withContext(Dispatchers.IO) { disk.invalidate(key) }
        if (ProbeGate.scrollTraceOn) {
            MineLog.w("ChatScroll", "markdown miss sid=${session.takeLast(6)} msg=${message.takeLast(6)} part=$part")
        }
        return loadMarkdownArtifact(text, latex).also { queue.trySend(Write(key, it, session)) }
    }

    suspend fun reportDiskUsage(session: String, stage: String, entryBytes: Int = 0) {
        if (!ProbeGate.scrollTraceOn) return
        withContext(Dispatchers.IO) {
            val usage = disk.usage(FinalMarkdownKey.sessionId(session))
            MineLog.w(
                "ChatScroll",
                "markdown disk sid=${session.takeLast(6)} stage=$stage entry=$entryBytes bytes=${usage.bytes} " +
                    "sessionBytes=${usage.sessionBytes} charged=${usage.charged} peak=${usage.peakCharged}",
            )
        }
    }
}

internal fun ChatMessagePart.markdownSource(): String? = when (this) {
    is ChatMessagePart.Text -> content
    is ChatMessagePart.Summary -> content
    else -> null
}

private const val PREHEAT_VISIBLE_SPAN = 8
private const val PREHEAT_HEADROOM = 2

// 首帧覆盖窗：有效锚 ⇒ 视口窗（下 8 + 上 2）；无效锚（含 Bottom 哨兵 -1）⇒ 链尾一窗（初始视口在链尾）。
internal fun preheatWindowIndices(size: Int, anchor: Int?): List<Int> {
    if (size <= 0) return emptyList()
    if (anchor == null || anchor < 0 || anchor >= size) {
        val top = (size - PREHEAT_VISIBLE_SPAN - PREHEAT_HEADROOM).coerceAtLeast(0)
        return (size - 1 downTo top).toList()
    }
    val bottom = (anchor + PREHEAT_VISIBLE_SPAN).coerceAtMost(size - 1)
    val top = (anchor - PREHEAT_HEADROOM).coerceAtLeast(0)
    return (bottom downTo top).toList()
}
