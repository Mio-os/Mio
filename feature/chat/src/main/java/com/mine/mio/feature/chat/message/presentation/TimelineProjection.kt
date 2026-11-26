package com.mine.mio.feature.chat.message.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.component.LocalHomeChatWindow
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.DisplaySkinHandle
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKeyMapper
import com.mine.mio.feature.chat.message.parts.withInlineSearchCitations
import com.mine.mio.feature.chat.message.parts.richtext.LocalChatProjector
import com.mine.mio.feature.chat.message.rememberStreamForeground

internal data class PagePresentation(
    val timeline: TimelinePresentation,
    val textStates: Map<DocumentId, TextPresentationState>,
    val fullMessages: List<ChatMessage>,
    val baselineMessages: List<ChatMessage> = emptyList(),
    val baselineSources: Map<DocumentId, String> = emptyMap(),
    val foreground: State<Any?>? = null,
    val sourceBaselines: Map<DocumentId, Int> = emptyMap(),
    val liveParts: Set<DocumentId> = emptySet(),
    val liveMessageId: String? = null,
    val sessionId: String = "",
    val rawMessages: List<ChatMessage> = fullMessages,
)

private class ObservedMessages {
    var sourceIds: Set<DocumentId> = emptySet()
    var initialParts: Set<DocumentId> = emptySet()
    var epoch: Any? = Any()
    val baselines = LinkedHashMap<DocumentId, Int>()
    val liveParts = LinkedHashSet<DocumentId>()
}

internal fun PagePresentation.isNewLiveRow(row: ChatRow): Boolean {
    if (row.key.messageId != liveMessageId) return false
    val id = DocumentId(sessionId, row.key.messageId, row.key.partKey)
    if (id in liveParts) return true
    val text = textStates[id]?.current
    if (text?.animating == true && row.s1Span.start >= (sourceBaselines[id] ?: Int.MAX_VALUE)) return true
    if (row.payload is RowPayload.ChromePayload && row.payload.tag == "header") return textStates.any { (key, value) ->
        key.messageId == row.key.messageId && value.current.animating && sourceBaselines[key] == 0
    } || liveParts.any { it.messageId == row.key.messageId }
    return false
}

/** Both historical and running messages use this exact source -> semantic document -> row
 * path. Rendering a row never parses, paces or decides its source completion a second time. */
@Composable
internal fun rememberTimelineProjection(
    messages: List<ChatMessage>, generating: Boolean, sessionId: String, newerCount: Int,
    config: MessageDisplayConfig, skin: DisplaySkinHandle?, macro: DisplayMacroEvaluator?, consumer: ConsumerKey,
    baselineMessages: List<ChatMessage> = emptyList(),
    following: Boolean = true, visibleSources: Set<DocumentId> = emptySet(),
    beforeCommit: () -> Unit = {},
): PagePresentation {
    val projector = LocalChatProjector.current
    val home = LocalHomeChatWindow.current
    val renderInputs = MarkdownDisplayInputs(config.latexEnabled, skin, macro, html = config.htmlEnabled)
    val window = home?.returnSource?.takeIf { it.session == sessionId && it.markdown == config.markdownEnabled && it.display.sameRenderKey(renderInputs) }
    val skinBootstrap = remember(consumer, skin, renderInputs.macroStamp) {
        bootstrapTimelineSkin(window, sessionId, messages, baselineMessages, newerCount, renderInputs)
    }
    val skinned = rememberTimelineSkin(messages, newerCount, skin, macro, baselineMessages, consumer, skinBootstrap)
    val partKeys = remember(skinned.rawMessages) { timelinePartKeys(skinned.rawMessages) }
    val baselineKeys = remember(skinned.rawBaseline) { timelinePartKeys(skinned.rawBaseline) }
    val displayed = skinned.messages
    val full = remember(displayed, config.markdownEnabled) {
        displayed.map { message ->
            if (config.markdownEnabled && message.role == ChatRole.Assistant)
                message.copy(parts = message.parts.withInlineSearchCitations()) else message
        }
    }
    val observed = remember(consumer) { ObservedMessages() }
    val foregroundState = rememberStreamForeground()
    val foreground = foregroundState.value.takeIf { LocalNavForeground.current }
    if (observed.epoch !== foreground) {
        observed.baselines.clear(); observed.liveParts.clear(); observed.sourceIds = emptySet(); observed.epoch = foreground
        observed.initialParts = messages.flatMapTo(HashSet()) { message ->
            PartKeyMapper.map(message.parts).map { (part, _) -> DocumentId(sessionId, message.id, part) }
        }
    }
    val liveId = messages.lastOrNull()?.takeIf { generating && newerCount == 0 && it.role == ChatRole.Assistant }?.id
    val states = LinkedHashMap<DocumentId, TextPresentationState>()
    val sources = LinkedHashMap<DocumentId, TextPresentation>()
    val fixedBaseline = remember(skinned.baseline, config.markdownEnabled) {
        skinned.baseline.map { message ->
            if (config.markdownEnabled && message.role == ChatRole.Assistant)
                message.copy(parts = message.parts.withInlineSearchCitations()) else message
        }
    }
    val baseline = remember(fixedBaseline, baselineKeys, sessionId) {
        buildMap<DocumentId, String> {
            fixedBaseline.forEach { message -> message.timelineParts(baselineKeys).forEach { (key, part) ->
                when (part) {
                    is ChatMessagePart.Text -> put(DocumentId(sessionId, message.id, key), part.content)
                    is ChatMessagePart.Summary -> put(DocumentId(sessionId, message.id, key), part.content)
                    is ChatMessagePart.Thinking -> put(DocumentId(sessionId, message.id, key), part.content)
                    else -> Unit
                }
            } }
        }
    }
    // Frame snapshots and writer submission share this restart scope. A child provider must
    // not retain these builders while only its content recomposes on source-frame updates.
    val released = ArrayList<ChatMessage>(full.size)
    for (message in full) key(message.id) {
        val parts = message.timelineParts(partKeys).map { (partKey, part) ->
            val key = DocumentId(sessionId, message.id, partKey)
            if (key !in observed.baselines) {
                val existing = key in observed.initialParts || key in baseline
                val initialLength = when (part) {
                    is ChatMessagePart.Text -> part.content.length
                    is ChatMessagePart.Summary -> part.content.length
                    is ChatMessagePart.Thinking -> part.content.length
                    else -> 0
                }
                observed.baselines[key] = if (existing) initialLength else 0
                if (!existing && message.id == liveId) observed.liveParts += key
            }
            val text = when (part) {
                is ChatMessagePart.Text -> part.content
                is ChatMessagePart.Summary -> part.content
                is ChatMessagePart.Thinking -> part.content
                else -> return@map part
            }
            val id = DocumentId(sessionId, message.id, partKey)
            val state = key(partKey) {
                val observedForeground = foreground.takeIf { following || id in visibleSources }
                rememberTextPresentation(text, message.id != liveId, id, observedForeground,
                    liveAppend = message.id == liveId && (id in observed.sourceIds || id !in observed.initialParts),
                    initialBaseline = baseline[id], consumerKey = consumer)
            }
            states[id] = state
            sources[id] = state.current
            when (part) {
                is ChatMessagePart.Text -> part.copy(content = state.current.releasedText)
                is ChatMessagePart.Summary -> part.copy(content = state.current.releasedText)
                is ChatMessagePart.Thinking -> part.copy(content = state.current.releasedText)
                else -> part
            }
        }
        released += message.copy(parts = parts)
    }
    SideEffect { observed.sourceIds = states.keys.toSet() }
    val options = remember(config.markdownEnabled, config.latexEnabled, config.htmlEnabled) {
        DisplayOptions(config.markdownEnabled, config.latexEnabled, config.htmlEnabled)
    }
    val showingStream = liveId ?: full.lastOrNull()?.id?.takeIf { sources.values.any { source -> source.hasBacklog } }
    val owner = remember(projector, consumer, sessionId) {
        TimelineDocuments(projector, consumer, sessionId, if (skinned.ready) bootstrapTimeline(window?.presentation,
            skinned.rawMessages, released, sources, options, sessionId, projector, consumer, showingStream, partKeys) else null)
    }
    val latestBeforeCommit = rememberUpdatedState(beforeCommit)
    SideEffect { owner.beforeCommit = { latestBeforeCommit.value() } }
    val input = TimelineInput(released.toList(), sources.toMap(), options, showingStream, partKeys)
    SideEffect {
        if (skinned.ready) {
            owner.submit(input)
            home?.presented(sessionId, owner.current, skinned.rawMessages)
        }
    }
    LaunchedEffect(owner) { owner.consume() }
    DisposableEffect(projector, consumer) { onDispose { projector.releaseConsumer(consumer) } }
    return PagePresentation(owner.current, states.toMap(), if (skinned.ready) full else messages, fixedBaseline, baseline, foregroundState,
        observed.baselines.toMap(), observed.liveParts.toSet(), liveId, sessionId, if (skinned.ready) skinned.rawMessages else messages)
}
