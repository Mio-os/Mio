package com.mine.mio.feature.chat.message.run

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.CanonicalSelectionDocument
import com.mine.mio.feature.chat.message.DisplaySkinHandle
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageSelectionBody
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.ChatDocumentCompiler
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.PartKeyMapper
import com.mine.mio.feature.chat.message.document.SourceStamp
import com.mine.mio.feature.chat.message.document.documentSelectionText
import com.mine.mio.feature.chat.message.parts.richtext.LocalChatProjector
import com.mine.mio.feature.chat.message.presentation.ConsumerKey
import com.mine.mio.feature.chat.message.presentation.TextPresentationState
import com.mine.mio.feature.chat.message.presentation.rememberTextPresentation
import com.mine.mio.feature.chat.message.presentation.rememberTimelineSkin
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

private const val SyncStaticCompileLimit = 8_000
private const val SyncLiveCompileLimit = 2_000

@Immutable
internal data class RunDocumentSnapshot(
    val messages: List<ChatMessage>,
    val rawMessages: List<ChatMessage>,
    val documents: Map<DocumentId, ChatDocument>,
    val liveReleasedTexts: Map<DocumentId, String>,
    val canonicalSelection: Map<DocumentId, CanonicalSelectionDocument>,
    val selectionBodies: Map<String, MessageSelectionBody>,
    val liveMessageId: String?,
    val hasStreamingBacklog: Boolean,
    val ready: Boolean,
)

private data class LiveDocInput(
    val docId: DocumentId,
    val releasedText: String,
    val stamp: SourceStamp,
    val state: TextPresentationState,
)

/**
 * 统一文档生产器（单页唯一所有者）：
 * - 历史/静态消息直接命中不可变 LRU 缓存（短文未命中同步入缓存，超长文后台编译），不挂 PresentationCursor；
 * - 仅当前活跃流式助手消息挂载 PresentationCursor，按前景帧节奏平滑排空，绝不回闪未放行原文。
 */
@Composable
internal fun rememberRunDocuments(
    messages: List<ChatMessage>,
    generating: Boolean,
    sessionId: String,
    newerCount: Int,
    config: MessageDisplayConfig,
    skin: DisplaySkinHandle?,
    macroEvaluator: DisplayMacroEvaluator?,
    consumer: ConsumerKey,
    initialBaseline: ChatMessage? = null,
): RunDocumentSnapshot {
    val projector = LocalChatProjector.current
    val foreground = LocalNavForeground.current
    val foregroundToken = remember(foreground) { if (foreground) Any() else null }
    val options = remember(config.markdownEnabled, config.latexEnabled, config.htmlEnabled) {
        DisplayOptions(
            markdownEnabled = config.markdownEnabled,
            latexEnabled = config.latexEnabled,
            htmlEnabled = config.htmlEnabled,
        )
    }

    val baselineList = remember(initialBaseline) { listOfNotNull(initialBaseline) }
    val skinSnap = rememberTimelineSkin(
        messages = messages,
        newerCount = newerCount,
        skin = skin,
        macro = macroEvaluator,
        baseline = baselineList,
        consumer = consumer,
    )
    val displayMessages = skinSnap.messages
    val liveId = displayMessages.lastOrNull()
        ?.takeIf { generating && newerCount == 0 && it.role == ChatRole.Assistant }
        ?.id

    val baselineTextByKey = remember(skinSnap.baseline, liveId) {
        val base = skinSnap.baseline.firstOrNull { it.id == liveId } ?: return@remember emptyMap<PartKey, String>()
        PartKeyMapper.map(base.parts).mapNotNull { (partKey, part) ->
            (part as? ChatMessagePart.Text)?.content?.let { partKey to it }
        }.toMap()
    }

    val liveInputs = LinkedHashMap<DocumentId, LiveDocInput>()
    val liveReleasedTexts = LinkedHashMap<DocumentId, String>()
    val liveMessage = liveId?.let { id -> displayMessages.lastOrNull { it.id == id } }
    if (liveMessage != null) {
        val mapped = remember(liveMessage.id, liveMessage.parts) { PartKeyMapper.map(liveMessage.parts) }
        for ((partKey, part) in mapped) {
            if (partKey is PartKey.TransientBlank || part !is ChatMessagePart.Text || part.content.isBlank()) continue
            val docId = DocumentId(sessionId, liveMessage.id, partKey)
            key(docId) {
                val presentation = rememberTextPresentation(
                    fullSource = part.content,
                    networkTerminal = !generating,
                    sourceKey = docId,
                    foreground = foregroundToken,
                    liveAppend = true,
                    initialBaseline = baselineTextByKey[partKey],
                    consumerKey = consumer,
                )
                SideEffect { presentation.markPlaced() }
                val cur = presentation.current
                liveInputs[docId] = LiveDocInput(docId, cur.releasedText, cur.payloadStamp, presentation)
                liveReleasedTexts[docId] = cur.releasedText
            }
        }
    }

    val compiledDocs = remember(consumer, options) { mutableStateMapOf<DocumentId, ChatDocument>() }
    val liveCompilers = remember(consumer, options) { HashMap<DocumentId, ChatDocumentCompiler>() }
    val mergedDocs = LinkedHashMap<DocumentId, ChatDocument>()
    val pendingStatic = ArrayList<Pair<DocumentId, String>>()
    val activeDocIds = HashSet<DocumentId>()

    if (config.markdownEnabled && skinSnap.ready) {
        for (message in displayMessages) {
            for ((partKey, part) in PartKeyMapper.map(message.parts)) {
                if (partKey is PartKey.TransientBlank || part !is ChatMessagePart.Text || part.content.isBlank()) continue
                val docId = DocumentId(sessionId, message.id, partKey)
                activeDocIds += docId
                val live = liveInputs[docId]
                if (live != null) {
                    val existing = compiledDocs[docId]?.takeIf {
                        it.s1Source == live.releasedText && it.stamp == live.stamp && it.options == options
                    }
                    val doc = existing ?: when {
                        live.stamp.completionMode == CompletionMode.TERMINAL ->
                            projector.getCachedForRequest(docId, live.stamp, live.releasedText, options)
                        else -> null
                    } ?: if (live.releasedText.length <= SyncLiveCompileLimit) {
                        val compiler = liveCompilers.getOrPut(docId) { ChatDocumentCompiler() }
                        compiler.compile(docId, live.stamp, options, live.releasedText)
                    } else {
                        compiledDocs[docId]
                    }
                    if (doc != null) mergedDocs[docId] = doc
                } else {
                    val existing = compiledDocs[docId]?.takeIf {
                        it.s1Source == part.content && it.options == options && it.stamp.completionMode == CompletionMode.TERMINAL
                    }
                    if (existing != null) {
                        mergedDocs[docId] = existing
                    } else {
                        val stamp = SourceStamp(0L, 1L, CompletionMode.TERMINAL)
                        val cached = projector.getCachedForRequest(docId, stamp, part.content, options)
                        if (cached != null) {
                            mergedDocs[docId] = cached
                        } else if (part.content.length <= SyncStaticCompileLimit) {
                            mergedDocs[docId] = projector.compileTerminalSync(ChatDocumentCompiler(), docId, stamp, options, part.content)
                        } else {
                            compiledDocs[docId]?.let { mergedDocs[docId] = it }
                            pendingStatic += docId to part.content
                        }
                    }
                }
            }
        }
    }

    SideEffect {
        if (skinSnap.ready) {
            compiledDocs.keys.retainAll(activeDocIds)
            liveCompilers.keys.retainAll(liveInputs.keys)
        }
    }

    val staticKey = pendingStatic.map { it.first to it.second.length }
    LaunchedEffect(options, staticKey) {
        if (pendingStatic.isEmpty()) return@LaunchedEffect
        coroutineScope {
            pendingStatic.asReversed().chunked(4).forEach { batch ->
                val built = batch.map { (docId, text) ->
                    async { docId to projector.prepareDocument(docId, text, options) }
                }.awaitAll()
                for ((docId, doc) in built) compiledDocs[docId] = doc
            }
        }
    }

    for ((docId, input) in liveInputs) {
        LaunchedEffect(docId, input.releasedText, input.stamp, options) {
            if (!config.markdownEnabled || input.releasedText.isEmpty()) return@LaunchedEffect
            val existing = mergedDocs[docId]
            if (existing != null && existing.s1Source == input.releasedText &&
                existing.stamp == input.stamp && existing.options == options
            ) {
                compiledDocs[docId] = existing
                return@LaunchedEffect
            }
            val compiler = liveCompilers.getOrPut(docId) { ChatDocumentCompiler() }
            compiledDocs[docId] = projector.compileIncremental(compiler, docId, input.stamp, options, input.releasedText)
        }
    }

    val docsSnapshot = mergedDocs.toMap()
    val selection = remember(displayMessages, docsSnapshot, sessionId, config.markdownEnabled, config.latexEnabled, config.htmlEnabled) {
        buildRunSelection(displayMessages, docsSnapshot, sessionId, config)
    }

    return RunDocumentSnapshot(
        messages = displayMessages,
        rawMessages = skinSnap.rawMessages,
        documents = docsSnapshot,
        liveReleasedTexts = liveReleasedTexts.toMap(),
        canonicalSelection = selection.first,
        selectionBodies = selection.second,
        liveMessageId = liveId,
        hasStreamingBacklog = liveInputs.values.any { it.state.current.hasBacklog },
        ready = skinSnap.ready,
    )
}

private fun buildRunSelection(
    messages: List<ChatMessage>,
    documents: Map<DocumentId, ChatDocument>,
    sessionId: String,
    config: MessageDisplayConfig,
): Pair<Map<DocumentId, CanonicalSelectionDocument>, Map<String, MessageSelectionBody>> {
    val canonical = LinkedHashMap<DocumentId, CanonicalSelectionDocument>()
    val bodies = LinkedHashMap<String, MessageSelectionBody>()
    for (message in messages) {
        val textParts = ArrayList<String>()
        val builder = StringBuilder()
        for ((partKey, part) in PartKeyMapper.map(message.parts)) {
            if (partKey is PartKey.TransientBlank) continue
            val content = when (part) {
                is ChatMessagePart.Text -> part.content.takeUnless(String::isBlank)
                is ChatMessagePart.Summary -> part.content.takeUnless(String::isBlank)
                else -> null
            } ?: continue
            textParts += content
            if (builder.isNotEmpty()) builder.append("\n\n")
            val docId = DocumentId(sessionId, message.id, partKey)
            val doc = documents[docId]
            if (doc != null) {
                canonical[docId] = CanonicalSelectionDocument(doc, builder.length)
                builder.append(documentSelectionText(doc))
            } else {
                builder.append(content)
            }
        }
        bodies[message.id] = MessageSelectionBody(
            parts = textParts,
            markdownEnabled = config.markdownEnabled,
            latexEnabled = config.latexEnabled,
            htmlEnabled = config.htmlEnabled,
            canonicalText = builder.toString().takeIf { it.isNotEmpty() },
        )
    }
    return canonical to bodies
}
