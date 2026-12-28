package com.mine.mio.feature.chat.message

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.pipeline.PreparedMessage

// 流式前缀缓存：沿硬回合边界复用已定稿历史前缀的所有拍平列表行（60Hz 流式吐字期历史 0 重算、0 分配）。
internal class ChatTimelineRowsCache {
    private var cachedPrefixMessages: List<ChatMessage> = emptyList()
    private var cachedPrefixPrepared: List<PreparedMessage?> = emptyList()
    private var cachedPrefixTurns: List<TurnRowPresentation> = emptyList()
    private var cachedConfigKey: Any? = null
    private var cachedPrefixRows: List<ChatTimelineRow> = emptyList()
    // 记录本会话实例生命周期内曾经在线流式输出过的助手消息 id：
    // 流式收尾原位升格（generating true→false）时维持同一 WholeBatch 行拓扑，避免在途表格/代码块销毁重建闪屏；
    // 切换或重新进入会话后会随 ChatTimelineRowsCache 重建自动清空，历史长文全量按段拍平。
    private val streamedInPlaceIds = HashSet<String>()
    // 记录本会话期内流式批次的头块数与剥离切点：
    // 首次跨阈值时 baseKey 保留原 WholeBatch 已展示的头块组（零缩高防 LazyColumn 截断 scrollOffset），
    // 流式收尾原位升格（generating true→false）时保持完全一致的拓扑与 key，零重建、零闪屏。
    private val streamedPeelStates = HashMap<String, StreamedPeelState>()
    private var lastResolvedRows: List<ChatTimelineRow> = emptyList()

    private fun reuseIfEqual(resolved: List<ChatTimelineRow>): List<ChatTimelineRow> {
        if (resolved == lastResolvedRows) return lastResolvedRows
        lastResolvedRows = resolved
        return resolved
    }

    fun resolve(
        messages: List<ChatMessage>,
        turnPresentations: List<TurnRowPresentation>,
        preparedMessages: Map<String, PreparedMessage>,
        generating: Boolean,
        newerCount: Int,
        hasUserMessage: Boolean,
        config: MessageDisplayConfig,
        readOnly: Boolean,
    ): List<ChatTimelineRow> {
        if (messages.isEmpty()) return reuseIfEqual(emptyList())
        if (generating && newerCount == 0) {
            val tail = messages.last()
            if (tail.role == ChatRole.Assistant && !isSummaryMessage(tail)) {
                streamedInPlaceIds.add(tail.id)
            }
        }
        var lastHard = messages.lastIndex
        while (lastHard >= 0 && !isTimelineHardBoundary(messages[lastHard])) {
            lastHard--
        }
        val tailStart = lastHard + 1
        if (tailStart <= 0 || turnPresentations.size != messages.size) {
            return reuseIfEqual(
                computeChatTimelineRows(
                    messages = messages,
                    turnPresentations = turnPresentations,
                    preparedMessages = preparedMessages,
                    generating = generating,
                    newerCount = newerCount,
                    hasUserMessage = hasUserMessage,
                    config = config,
                    readOnly = readOnly,
                    keepWholeBatchMessageIds = streamedInPlaceIds,
                    streamedPeelStates = streamedPeelStates,
                ),
            )
        }
        val configKey = listOf(
            config.markdownEnabled,
            config.latexEnabled,
            config.htmlEnabled,
            config.userAvatar,
            config.tokenStats,
            hasUserMessage,
            readOnly,
        )
        val prefixHit = cachedConfigKey == configKey &&
            cachedPrefixMessages.size == tailStart &&
            cachedPrefixTurns.size == tailStart &&
            run {
                var same = true
                for (i in 0 until tailStart) {
                    val m = messages[i]
                    if (m !== cachedPrefixMessages[i] ||
                        preparedMessages[m.id] !== cachedPrefixPrepared[i] ||
                        turnPresentations[i] != cachedPrefixTurns[i]
                    ) {
                        same = false
                        break
                    }
                }
                same
            }
        if (!prefixHit) {
            val prefixMsgs = messages.subList(0, tailStart).toList()
            val prefixTurns = turnPresentations.subList(0, tailStart).toList()
            val prefixPrep = List(tailStart) { i -> preparedMessages[prefixMsgs[i].id] }
            cachedPrefixRows = computeChatTimelineRows(
                messages = prefixMsgs,
                turnPresentations = prefixTurns,
                preparedMessages = preparedMessages,
                generating = false,
                newerCount = 1,
                hasUserMessage = hasUserMessage,
                config = config,
                readOnly = readOnly,
                indexOffset = 0,
                keepWholeBatchMessageIds = streamedInPlaceIds,
                streamedPeelStates = streamedPeelStates,
            )
            cachedPrefixMessages = prefixMsgs
            cachedPrefixPrepared = prefixPrep
            cachedPrefixTurns = prefixTurns
            cachedConfigKey = configKey
        }
        if (tailStart >= messages.size) return reuseIfEqual(cachedPrefixRows)
        val tailRows = computeChatTimelineRows(
            messages = messages.subList(tailStart, messages.size),
            turnPresentations = turnPresentations.subList(tailStart, turnPresentations.size).map { pres ->
                if (pres.turnEndIndex >= tailStart) pres.copy(turnEndIndex = pres.turnEndIndex - tailStart) else pres
            },
            preparedMessages = preparedMessages,
            generating = generating,
            newerCount = newerCount,
            hasUserMessage = hasUserMessage,
            config = config,
            readOnly = readOnly,
            indexOffset = tailStart,
            keepWholeBatchMessageIds = streamedInPlaceIds,
            streamedPeelStates = streamedPeelStates,
        )
        if (tailRows.isEmpty()) return reuseIfEqual(cachedPrefixRows)
        val out = ArrayList<ChatTimelineRow>(cachedPrefixRows.size + tailRows.size)
        if (cachedPrefixRows.isNotEmpty()) {
            for (i in 0 until cachedPrefixRows.lastIndex) {
                out.add(cachedPrefixRows[i])
            }
            out.add(cachedPrefixRows.last().withGapAfter(ChatRowGap.TurnGap))
        }
        out.addAll(tailRows)
        return reuseIfEqual(out)
    }
}

private fun isTimelineHardBoundary(message: ChatMessage): Boolean {
    if (isSummaryMessage(message)) return true
    if (message.role == ChatRole.User) return !isIntraTurnEventMessage(message)
    return false
}
