package com.mine.mio.feature.chat.message.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.feature.chat.message.DisplaySkinHandle
import com.mine.mio.feature.chat.message.transformPartsCached
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext

internal data class TimelineSkinSnapshot(val messages: List<ChatMessage>, val baseline: List<ChatMessage>,
    val rawMessages: List<ChatMessage> = messages, val rawBaseline: List<ChatMessage> = baseline,
    val ready: Boolean = true)
private data class SkinRequest(val messages: List<ChatMessage>, val newer: Int, val baseline: List<ChatMessage>)

/** Skin conversion has a single page owner and a conflated inbox, not one asynchronous
 * retained-face implementation in every row. Full source events continue independently. */
@Composable
internal fun rememberTimelineSkin(
    messages: List<ChatMessage>, newerCount: Int, skin: DisplaySkinHandle?, macro: DisplayMacroEvaluator?,
    baseline: List<ChatMessage>, consumer: ConsumerKey, initial: TimelineSkinSnapshot? = null,
): TimelineSkinSnapshot {
    if (skin?.scripts.isNullOrEmpty()) return TimelineSkinSnapshot(messages, baseline)
    val currentSkin = requireNotNull(skin)
    val requests = remember(consumer, currentSkin, macro?.contextStamp) { Channel<SkinRequest>(Channel.CONFLATED) }
    var shown by remember(consumer, currentSkin, macro?.contextStamp) {
        mutableStateOf(initial ?: TimelineSkinSnapshot(emptyList(), emptyList(), ready = false))
    }
    SideEffect { requests.trySend(SkinRequest(messages, newerCount, baseline)) }
    LaunchedEffect(requests) {
        for (request in requests) {
            val transformed = withContext(Dispatchers.Default) {
                val depths = request.messages.mapIndexed { index, message -> message.id to request.messages.lastIndex - index + request.newer }.toMap()
                fun convert(source: List<ChatMessage>) = source.mapIndexed { index, message ->
                    val depth = depths[message.id] ?: (source.lastIndex - index + request.newer)
                    val parts = transformPartsCached(message.role, message.parts, depth,
                        currentSkin.scripts, currentSkin.scriptsStamp, macro?.contextStamp.orEmpty(), macro, true)
                    currentSkin.recordSettled(message.id, message.role, depth, macro?.contextStamp.orEmpty(),
                        message.parts, parts.fresh)
                    message.copy(parts = parts.parts)
                }
                TimelineSkinSnapshot(convert(request.messages), convert(request.baseline), request.messages, request.baseline)
            }
            shown = transformed
        }
    }
    return shown
}
