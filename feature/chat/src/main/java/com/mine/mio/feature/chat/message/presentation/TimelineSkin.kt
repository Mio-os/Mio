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
import com.mine.mio.feature.chat.message.skinnedPartsIfCached
import com.mine.mio.feature.chat.message.transformPartsCached
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext

internal data class TimelineSkinSnapshot(
    val messages: List<ChatMessage>,
    val baseline: List<ChatMessage>,
    val rawMessages: List<ChatMessage> = messages,
    val rawBaseline: List<ChatMessage> = baseline,
    val ready: Boolean = true,
)

private data class SkinRequest(
    val messages: List<ChatMessage>,
    val newer: Int,
    val baseline: List<ChatMessage>,
    val skin: DisplaySkinHandle,
    val macro: DisplayMacroEvaluator?,
    val macroStamp: String,
)

private fun cachedSkinSnapshot(
    messages: List<ChatMessage>,
    newerCount: Int,
    baseline: List<ChatMessage>,
    skin: DisplaySkinHandle,
    macroStamp: String,
): TimelineSkinSnapshot? {
    if (messages.isEmpty()) return TimelineSkinSnapshot(messages, baseline)
    val depths = messages.mapIndexed { index, msg -> msg.id to (messages.lastIndex - index + newerCount) }.toMap()
    var missing = 0
    var hits = 0
    fun lookup(source: List<ChatMessage>) = source.mapIndexed { index, msg ->
        val depth = depths[msg.id] ?: (source.lastIndex - index + newerCount)
        val res = skinnedPartsIfCached(msg.role, msg.parts, depth, skin.scriptsStamp, macroStamp, true)
        missing += res.missing
        if (res.missing == 0 && msg.parts.isNotEmpty()) hits++
        msg.copy(parts = res.parts)
    }
    val skinnedMessages = lookup(messages)
    val skinnedBaseline = lookup(baseline)
    return if (missing == 0 || hits > 0) {
        TimelineSkinSnapshot(skinnedMessages, skinnedBaseline, messages, baseline, ready = true)
    } else {
        null
    }
}

/**
 * 显示正则换肤单页通道：
 * - `shown` 按 consumer 持久保留，已就绪后即便中途切模型/宏指纹变动也不退回 `ready = false` 卸载整列；
 * - 后台 CONFLATED Channel 串行计算后原子替换，零整屏闪白转圈。
 */
@Composable
internal fun rememberTimelineSkin(
    messages: List<ChatMessage>,
    newerCount: Int,
    skin: DisplaySkinHandle?,
    macro: DisplayMacroEvaluator?,
    baseline: List<ChatMessage>,
    consumer: ConsumerKey,
    initial: TimelineSkinSnapshot? = null,
): TimelineSkinSnapshot {
    if (skin?.scripts.isNullOrEmpty()) return TimelineSkinSnapshot(messages, baseline)
    val currentSkin = requireNotNull(skin)
    val macroStamp = macro?.contextStamp.orEmpty()
    val requests = remember(consumer) { Channel<SkinRequest>(Channel.CONFLATED) }
    var shown by remember(consumer) {
        val warm = initial ?: cachedSkinSnapshot(messages, newerCount, baseline, currentSkin, macroStamp)
        mutableStateOf(warm ?: TimelineSkinSnapshot(emptyList(), emptyList(), ready = false))
    }
    SideEffect {
        requests.trySend(SkinRequest(messages, newerCount, baseline, currentSkin, macro, macroStamp))
    }
    LaunchedEffect(requests) {
        for (request in requests) {
            val transformed = withContext(Dispatchers.Default) {
                val depths = request.messages.mapIndexed { index, message ->
                    message.id to (request.messages.lastIndex - index + request.newer)
                }.toMap()
                fun convert(source: List<ChatMessage>) = source.mapIndexed { index, message ->
                    val depth = depths[message.id] ?: (source.lastIndex - index + request.newer)
                    val parts = transformPartsCached(
                        message.role, message.parts, depth,
                        request.skin.scripts, request.skin.scriptsStamp, request.macroStamp, request.macro, true,
                    )
                    request.skin.recordSettled(
                        message.id, message.role, depth, request.macroStamp, message.parts, parts.fresh,
                    )
                    message.copy(parts = parts.parts)
                }
                TimelineSkinSnapshot(convert(request.messages), convert(request.baseline), request.messages, request.baseline)
            }
            shown = transformed
        }
    }
    return shown
}
