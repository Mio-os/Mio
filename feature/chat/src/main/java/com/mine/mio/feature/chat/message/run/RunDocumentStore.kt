package com.mine.mio.feature.chat.message.run

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    val onRunPlaced: (List<String>) -> Unit,
)

private data class LiveDocInput(
    val docId: DocumentId,
    val releasedText: String,
    val stamp: SourceStamp,
    val state: TextPresentationState,
)

/**
 * 统一文档生产器（单页唯一所有者）：
 * - 短文主线程同步快路径 + 长文走 [RunDocumentPipeline] 单通道 CONFLATED 后台非取消编译；
 * - 主线程与后台各自独占编译器实例，且对流式文档严格保持前缀单调，跨 2000 字零回退零消失；
 * - 粘性 liveId 保活未排空游标，等真实落屏回调 [onTextPlaced] 后平滑排空至 TERMINAL。
 */
@Composable
internal fun rememberRunDocuments(
    messages: List<ChatMessage>,
    generating: Boolean,
    awaiting: Boolean,
    sessionId: String,
    newerCount: Int,
    config: MessageDisplayConfig,
    skin: DisplaySkinHandle?,
    macroEvaluator: DisplayMacroEvaluator?,
    consumer: ConsumerKey,
    foregroundToken: Any?,
    initialBaseline: ChatMessage? = null,
): RunDocumentSnapshot {
    val projector = LocalChatProjector.current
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
    val activeGenerating = generating || awaiting

    var stickyLiveId by remember(consumer) { mutableStateOf<String?>(null) }
    val trailingAssistantId = displayMessages.lastOrNull()
        ?.takeIf { newerCount == 0 && it.role == ChatRole.Assistant }
        ?.id
    val liveId = when {
        activeGenerating && trailingAssistantId != null -> trailingAssistantId
        !activeGenerating && stickyLiveId != null && displayMessages.any { it.id == stickyLiveId } -> stickyLiveId
        else -> null
    }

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
                    networkTerminal = !activeGenerating,
                    sourceKey = docId,
                    foreground = foregroundToken,
                    liveAppend = true,
                    initialBaseline = baselineTextByKey[partKey],
                    consumerKey = consumer,
                )
                val cur = presentation.current
                liveInputs[docId] = LiveDocInput(docId, cur.releasedText, cur.payloadStamp, presentation)
                liveReleasedTexts[docId] = cur.releasedText
            }
        }
    }
    val hasBacklog = liveInputs.values.any { it.state.current.hasBacklog }
    SideEffect {
        stickyLiveId = when {
            activeGenerating && trailingAssistantId != null -> trailingAssistantId
            hasBacklog -> liveId
            else -> null
        }
    }

    val pipeline = remember(projector, consumer, options) { RunDocumentPipeline(projector, options) }
    LaunchedEffect(pipeline) { pipeline.consume() }
    val bgDocs = pipeline.snapshot

    val syncLiveCompilers = remember(consumer, options) { HashMap<DocumentId, ChatDocumentCompiler>() }
    val retainedLiveDocs = remember(consumer, options) { HashMap<DocumentId, ChatDocument>() }

    val mergedDocs = LinkedHashMap<DocumentId, ChatDocument>()
    val liveBgPayloads = LinkedHashMap<DocumentId, Pair<String, SourceStamp>>()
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
                    val bgValid = bgDocs[docId]?.takeIf { it.isValidForLive(live.releasedText, live.stamp, options) }
                    val retainedValid = retainedLiveDocs[docId]?.takeIf { it.isValidForLive(live.releasedText, live.stamp, options) }
                    var best = pickNewerDoc(bgValid, retainedValid)
                    val exactMatch = best != null && best.s1Source == live.releasedText && best.stamp == live.stamp
                    if (!exactMatch) {
                        val cached = if (live.stamp.completionMode == CompletionMode.TERMINAL) {
                            projector.getCachedForRequest(docId, live.stamp, live.releasedText, options)
                        } else null
                        if (cached != null) {
                            best = pickNewerDoc(best, cached)
                        } else if (live.releasedText.length <= SyncLiveCompileLimit) {
                            val compiler = syncLiveCompilers.getOrPut(docId) { ChatDocumentCompiler() }
                            val compiled = compiler.compile(docId, live.stamp, options, live.releasedText)
                            best = pickNewerDoc(best, compiled)
                        } else {
                            liveBgPayloads[docId] = live.releasedText to live.stamp
                        }
                    }
                    if (best != null) {
                        retainedLiveDocs[docId] = best
                        mergedDocs[docId] = best
                    }
                } else {
                    val bgReady = bgDocs[docId]?.takeIf {
                        it.s1Source == part.content && it.options == options && it.stamp.completionMode == CompletionMode.TERMINAL
                    }
                    if (bgReady != null) {
                        mergedDocs[docId] = bgReady
                    } else {
                        val stamp = SourceStamp(0L, 1L, CompletionMode.TERMINAL)
                        val cached = projector.getCachedForRequest(docId, stamp, part.content, options)
                        if (cached != null) {
                            mergedDocs[docId] = cached
                        } else if (part.content.length <= SyncStaticCompileLimit) {
                            mergedDocs[docId] = projector.compileTerminalSync(ChatDocumentCompiler(), docId, stamp, options, part.content)
                        } else {
                            val fallback = bgDocs[docId]?.takeIf { it.options == options }
                                ?: retainedLiveDocs[docId]?.takeIf { it.options == options && part.content.startsWith(it.s1Source) }
                            if (fallback != null) mergedDocs[docId] = fallback
                            pendingStatic += docId to part.content
                        }
                    }
                }
            }
        }
    }

    val request = if (config.markdownEnabled && skinSnap.ready) {
        RunCompileRequest(liveBgPayloads.toMap(), pendingStatic.toList(), activeDocIds.toSet())
    } else null

    SideEffect {
        if (skinSnap.ready) {
            syncLiveCompilers.keys.retainAll(liveInputs.keys)
            retainedLiveDocs.keys.retainAll(activeDocIds)
            if (request != null) pipeline.submit(request)
        }
    }

    val liveStatesRef = remember(consumer) { HashMap<DocumentId, TextPresentationState>() }
    SideEffect {
        liveStatesRef.clear()
        for ((id, input) in liveInputs) liveStatesRef[id] = input.state
    }
    val onRunPlaced = remember(liveStatesRef) {
        { messageIds: List<String> ->
            for ((docId, state) in liveStatesRef) {
                if (docId.messageId in messageIds) state.markPlaced()
            }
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
        hasStreamingBacklog = hasBacklog,
        ready = skinSnap.ready,
        onRunPlaced = onRunPlaced,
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
