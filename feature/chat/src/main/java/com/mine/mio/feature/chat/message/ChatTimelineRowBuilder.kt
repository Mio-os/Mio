package com.mine.mio.feature.chat.message

import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.MarkdownRenderSegment
import com.mine.mio.core.contentui.render.SettledProseChunkSize
import com.mine.mio.core.contentui.render.batchSettledMarkdownBlocks
import com.mine.mio.core.contentui.render.parseToArtifactCached
import com.mine.mio.core.contentui.render.stableSegmentKey
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.parts.AssistantProcessTimeline
import com.mine.mio.feature.chat.message.parts.isReplyImage
import com.mine.mio.feature.chat.pipeline.MessagePartBlock
import com.mine.mio.feature.chat.pipeline.PreparedMessage

private const val FallbackParseMinChars = 600

private data class TurnBatchEntry(
    val messageIndex: Int,
    val message: ChatMessage,
    val prepared: PreparedMessage,
    val isMessageActive: Boolean,
    val batch: AssistantContentBatch,
)

private data class PreparedSlice(
    val suffixKey: String?,
    val slice: AssistantBubbleSlice,
    val contentType: String,
    val useBaseKey: Boolean = false,
)

// 将单批内容按需拍平为 1..K 个原生 LazyColumn 切片（短批保持 1 行，长 Markdown 拍平为无缝段行）。
private fun buildSlicesForBatch(
    entry: TurnBatchEntry,
    config: MessageDisplayConfig,
    keepWholeBatch: Boolean,
    streamedPeelCounts: MutableMap<String, Int>?,
): List<PreparedSlice> {
    val batch = entry.batch
    if (!config.markdownEnabled) {
        return wholeBatchSlice(entry)
    }

    if (keepWholeBatch) {
        buildStreamingPeeledSlices(entry, config, streamedPeelCounts)?.let { return it }
        return wholeBatchSlice(entry)
    }

    var shouldSplit = false
    for (item in batch.items) {
        val block = (item as? AssistantBodyItem.Content)?.block ?: continue
        val textPart = block.part as? ChatMessagePart.Text ?: continue
        val artifact = resolveTextArtifact(entry.prepared, block.partIndex, textPart.content, config, entry.isMessageActive) ?: continue
        val blocks = artifact.stableBlocks
        if (!entry.isMessageActive) {
            if (blocks.size > FlatSliceMinBlocks) {
                shouldSplit = true
                break
            }
            if (blocks.size > FlatSliceMinSegments) {
                val segs = batchSettledMarkdownBlocks(blocks, config.htmlEnabled)
                if (segs.size > FlatSliceMinSegments) {
                    shouldSplit = true
                    break
                }
            }
        } else if (blocks.size > StreamingSliceMinBlocks && artifact.frozenBlockCount >= SettledProseChunkSize) {
            shouldSplit = true
            break
        }
    }

    if (!shouldSplit) {
        return wholeBatchSlice(entry)
    }

    val out = mutableListOf<PreparedSlice>()
    val pendingAux = mutableListOf<AssistantBodyItem>()
    var auxOrd = 0

    fun flushAux(attachReplyImage: ChatMessagePart.Image? = null) {
        if (pendingAux.isEmpty() && attachReplyImage == null) return
        out.add(
            PreparedSlice(
                suffixKey = "aux:${auxOrd++}",
                slice = AssistantBubbleSlice.AuxiliaryItems(pendingAux.toList(), attachReplyImage),
                contentType = "assistant_bubble_aux",
            ),
        )
        pendingAux.clear()
    }

    for (item in batch.items) {
        val block = (item as? AssistantBodyItem.Content)?.block
        val textPart = block?.part as? ChatMessagePart.Text
        val artifact = if (block != null && textPart != null) {
            resolveTextArtifact(entry.prepared, block.partIndex, textPart.content, config, entry.isMessageActive)
        } else {
            null
        }
        if (block == null || textPart == null || artifact == null || artifact.stableBlocks.isEmpty()) {
            pendingAux.add(item)
            continue
        }
        flushAux()
        val blocks = artifact.stableBlocks
        if (!entry.isMessageActive) {
            val segments = batchSettledMarkdownBlocks(blocks, config.htmlEnabled)
            for (seg in segments) {
                val segType = when (seg) {
                    is MarkdownRenderSegment.ProseRun -> "assistant_slice_prose"
                    is MarkdownRenderSegment.Single -> "assistant_slice_block"
                }
                out.add(
                    PreparedSlice(
                        suffixKey = "p${block.partIndex}:${seg.stableSegmentKey()}",
                        slice = AssistantBubbleSlice.MarkdownSegment(block.partIndex, artifact, seg),
                        contentType = segType,
                    ),
                )
            }
        } else {
            val frozenCount = artifact.frozenBlockCount.coerceIn(0, blocks.size)
            if (frozenCount > 0) {
                val frozenSegments = batchSettledMarkdownBlocks(blocks.subList(0, frozenCount), config.htmlEnabled)
                for (seg in frozenSegments) {
                    val segType = when (seg) {
                        is MarkdownRenderSegment.ProseRun -> "assistant_slice_prose"
                        is MarkdownRenderSegment.Single -> "assistant_slice_block"
                    }
                    out.add(
                        PreparedSlice(
                            suffixKey = "p${block.partIndex}:${seg.stableSegmentKey()}",
                            slice = AssistantBubbleSlice.MarkdownSegment(block.partIndex, artifact, seg),
                            contentType = segType,
                        ),
                    )
                }
            }
            if (frozenCount < blocks.size) {
                val tailBlocks = blocks.subList(frozenCount, blocks.size).toList()
                out.add(
                    PreparedSlice(
                        suffixKey = "p${block.partIndex}:tail:$frozenCount",
                        slice = AssistantBubbleSlice.MarkdownBlocks(block.partIndex, artifact, frozenCount, tailBlocks),
                        contentType = "assistant_slice_tail",
                    ),
                )
            }
        }
    }
    flushAux(batch.replyImage)
    if (out.isNotEmpty()) {
        out[0] = out[0].copy(useBaseKey = true)
    }
    return out
}

private fun wholeBatchSlice(entry: TurnBatchEntry): List<PreparedSlice> {
    val batch = entry.batch
    val totalChars = batch.items.sumOf { item ->
        ((item as? AssistantBodyItem.Content)?.block?.part as? ChatMessagePart.Text)?.content?.length ?: 0
    }
    val hasRich = batch.items.any { item ->
        item is AssistantBodyItem.MediaTool ||
            (item as? AssistantBodyItem.Content)?.block?.part !is ChatMessagePart.Text
    } || batch.replyImage != null
    val cType = if (entry.isMessageActive || hasRich || totalChars >= AssistantRichTextCharsThreshold) {
        "assistant_bubble_rich"
    } else {
        "assistant_bubble_short"
    }
    return listOf(
        PreparedSlice(
            suffixKey = null,
            slice = AssistantBubbleSlice.WholeBatch(batch.items, batch.replyImage),
            contentType = cType,
            useBaseKey = true,
        ),
    )
}

// 流式超长文本批次零闪烁前缀剥离：
// - 短/中回复（<= StreamingSliceMinBlocks）保持 WholeBatch，与旧版零差异；
// - 超过阈值后将旧冻结块按稳定 block.stableKey 剥离到上方独立 LazyColumn 行，活跃尾块组始终保住 baseKey（O(1) 布局）。
private fun buildStreamingPeeledSlices(
    entry: TurnBatchEntry,
    config: MessageDisplayConfig,
    streamedPeelCounts: MutableMap<String, Int>?,
): List<PreparedSlice>? {
    val batch = entry.batch
    if (batch.items.size != 1 || batch.replyImage != null) return null
    val contentBlock = (batch.items[0] as? AssistantBodyItem.Content)?.block ?: return null
    val textPart = contentBlock.part as? ChatMessagePart.Text ?: return null
    val artifact = resolveTextArtifact(entry.prepared, contentBlock.partIndex, textPart.content, config, entry.isMessageActive)
        ?: return null
    val blocks = artifact.stableBlocks
    if (blocks.size <= 1) return null

    val peelKey = "${entry.message.id}#b:${batch.batchKey}"
    val prevPeel = streamedPeelCounts?.get(peelKey) ?: 0
    val peelCount = if (entry.isMessageActive) {
        val minFrozenToStart = StreamingSliceMinBlocks - StreamingTailKeepFrozenBlocks
        val ready = prevPeel > 0 || (blocks.size > StreamingSliceMinBlocks && artifact.frozenBlockCount >= minFrozenToStart)
        if (!ready) return null
        val target = (artifact.frozenBlockCount - StreamingTailKeepFrozenBlocks).coerceAtLeast(0)
        maxOf(prevPeel, target).coerceAtMost(blocks.size - 1)
    } else {
        if (prevPeel <= 0) return null
        prevPeel.coerceAtMost(blocks.size - 1)
    }
    if (peelCount <= 0) return null
    streamedPeelCounts?.put(peelKey, peelCount)

    val out = ArrayList<PreparedSlice>(peelCount + 1)
    for (i in 0 until peelCount) {
        val block = blocks[i]
        out.add(
            PreparedSlice(
                suffixKey = "p${contentBlock.partIndex}:${block.stableKey}",
                slice = AssistantBubbleSlice.MarkdownSegment(
                    partIndex = contentBlock.partIndex,
                    artifact = artifact,
                    segment = MarkdownRenderSegment.Single(i, block),
                ),
                contentType = "assistant_slice_block",
                useBaseKey = false,
            ),
        )
    }
    out.add(
        PreparedSlice(
            suffixKey = null,
            slice = AssistantBubbleSlice.MarkdownBlocks(
                partIndex = contentBlock.partIndex,
                artifact = artifact,
                startIndex = peelCount,
                blocks = blocks.subList(peelCount, blocks.size).toList(),
            ),
            contentType = "assistant_slice_tail",
            useBaseKey = true,
        ),
    )
    return out
}

// 将消息列表与回合呈现计划拍平为极简原生 LazyColumn 行序列（含 Systrace MioBuildRows 区间标记）。
// keepWholeBatchMessageIds：本会话期内曾经历流式在线吐字的消息集合，原位升格终态时保持 WholeBatch 拓扑不变，
// 杜绝流式收尾瞬间把表格/代码块迁入新 LazyColumn 项引发节点销毁重建与像素闪屏；历史定稿消息默认全量拍平切片。
internal fun computeChatTimelineRows(
    messages: List<ChatMessage>,
    turnPresentations: List<TurnRowPresentation>,
    preparedMessages: Map<String, PreparedMessage> = emptyMap(),
    generating: Boolean = false,
    newerCount: Int = 0,
    hasUserMessage: Boolean = true,
    config: MessageDisplayConfig = MessageDisplayConfig(),
    readOnly: Boolean = false,
    indexOffset: Int = 0,
    keepWholeBatchMessageIds: Set<String> = emptySet(),
    streamedPeelCounts: MutableMap<String, Int>? = null,
): List<ChatTimelineRow> = traceBuildRows("MioBuildRows") {
    if (messages.isEmpty()) return@traceBuildRows emptyList()
    val turns = if (turnPresentations.size == messages.size) {
        turnPresentations
    } else {
        computeTurnPresentations(messages, preparedMessages, generating, newerCount, config)
    }
    val out = ArrayList<ChatTimelineRow>(messages.size * 3)
    var idx = 0
    while (idx < messages.size) {
        val msg = messages[idx]
        val pres = turns[idx]
        val globalIdx = idx + indexOffset

        if (pres.isSummaryMessage || isSummaryMessage(msg)) {
            val prepared = resolvePrepared(msg, idx, messages.size, newerCount, preparedMessages, config)
            val summaryEntry = prepared.blocks
                .filterIsInstance<MessagePartBlock.ContentBlock>()
                .firstOrNull { it.part is ChatMessagePart.Summary }
            if (summaryEntry != null) {
                out.add(
                    ChatTimelineRow.SummaryCard(
                        stableKey = msg.id,
                        messageIndex = globalIdx,
                        messageId = msg.id,
                        partIndex = summaryEntry.partIndex,
                        part = summaryEntry.part as ChatMessagePart.Summary,
                        gapAfter = ChatRowGap.TurnGap,
                    ),
                )
            }
            idx++
            continue
        }

        if (msg.role == ChatRole.User) {
            if (isEventTriggerMessage(msg)) {
                if (!pres.suppressStandaloneEventCard && pres.renderRow) {
                    out.add(
                        ChatTimelineRow.EventTrigger(
                            stableKey = msg.id,
                            messageIndex = globalIdx,
                            messageId = msg.id,
                            gapAfter = ChatRowGap.TurnGap,
                        ),
                    )
                }
            } else if (pres.renderRow) {
                if (config.userAvatar) {
                    out.add(
                        ChatTimelineRow.TurnHeader(
                            stableKey = "${msg.id}#hdr",
                            messageIndex = globalIdx,
                            messageId = msg.id,
                            isUser = true,
                            turnHeadMessageId = msg.id,
                            turnTimeline = AssistantProcessTimeline.Empty,
                            surging = false,
                            turnActive = false,
                            pureProcessTurn = false,
                            isGreeting = false,
                            gapAfter = ChatRowGap.HeaderToBodyGap,
                        ),
                    )
                }
                out.add(
                    ChatTimelineRow.UserBubble(
                        stableKey = msg.id,
                        messageIndex = globalIdx,
                        messageId = msg.id,
                        isPending = msg.createdAt == 0L,
                        gapAfter = ChatRowGap.TurnGap,
                    ),
                )
            }
            idx++
            continue
        }

        val headId = pres.turnHeadMessageId
        if (!pres.renderRow && headId == null) {
            idx++
            continue
        }
        val turnEnd = pres.turnEndIndex.coerceIn(idx, messages.lastIndex)
        var headIdx = idx
        for (i in idx..turnEnd) {
            if (turns[i].showHeader) {
                headIdx = i
                break
            }
        }
        val headMsg = messages[headIdx]
        val headPres = turns[headIdx]
        var tailIdx = headIdx
        for (i in idx..turnEnd) {
            if (turns[i].showBottomActions) tailIdx = i
        }
        val tailMsg = messages[tailIdx]
        val tailPres = turns[tailIdx]
        val isGreeting = !hasUserMessage
        val turnActive = headPres.turnActive

        val turnBatches = mutableListOf<TurnBatchEntry>()
        for (i in idx..turnEnd) {
            val m = messages[i]
            val p = turns[i]
            if (m.role != ChatRole.Assistant || !p.hasVisibleBody) continue
            val prepared = resolvePrepared(m, i, messages.size, newerCount, preparedMessages, config)
            val replyImage = prepared.parts.lastOrNull { it is ChatMessagePart.Image && it.isReplyImage() } as? ChatMessagePart.Image
            val msgBatches = extractAssistantBatches(prepared.blocks, replyImage)
            val msgActive = generating && newerCount == 0 && i == messages.lastIndex
            for (batch in msgBatches) {
                turnBatches.add(
                    TurnBatchEntry(
                        messageIndex = i + indexOffset,
                        message = m,
                        prepared = prepared,
                        isMessageActive = msgActive,
                        batch = batch,
                    ),
                )
            }
        }

        val deliverables = tailPres.turnDeliverables
        val statsMessage = tailPres.turnStatsMessage
        val hasStats = config.tokenStats && statsMessage != null && (statsMessage.usage != null || statsMessage.stats != null)
        // 流式期若尚无交付物与统计数据，绝不挂 0px 幽灵底栏行，避免末行频繁被正文推出视口触发 snapToTail。
        val hasFooter = deliverables.isNotEmpty() || hasStats || (!turnActive && !readOnly)
        val pureProcess = turnBatches.isEmpty()

        if (headPres.showHeader) {
            val headerGap = when {
                !pureProcess -> ChatRowGap.HeaderToBodyGap
                hasFooter -> ChatRowGap.ActionRowGap
                else -> ChatRowGap.TurnGap
            }
            out.add(
                ChatTimelineRow.TurnHeader(
                    stableKey = "${headMsg.id}#hdr",
                    messageIndex = headIdx + indexOffset,
                    messageId = headMsg.id,
                    isUser = false,
                    turnHeadMessageId = headMsg.id,
                    turnTimeline = headPres.turnTimeline,
                    surging = headPres.turnSurging,
                    turnActive = turnActive,
                    pureProcessTurn = pureProcess,
                    isGreeting = isGreeting,
                    gapAfter = headerGap,
                ),
            )
        }

        val totalBatches = turnBatches.size
        turnBatches.forEachIndexed { batchIdx, entry ->
            val position = when {
                totalBatches <= 1 -> BubbleGroupPosition.Solo
                batchIdx == 0 -> BubbleGroupPosition.First
                batchIdx == totalBatches - 1 -> BubbleGroupPosition.Last
                else -> BubbleGroupPosition.Middle
            }
            val isLastBatch = batchIdx == totalBatches - 1
            val endGap = when {
                !isLastBatch -> ChatRowGap.FusedBubbleGap
                hasFooter -> ChatRowGap.ActionRowGap
                else -> ChatRowGap.TurnGap
            }
            val slices = buildSlicesForBatch(
                entry = entry,
                config = config,
                keepWholeBatch = entry.isMessageActive || entry.message.id in keepWholeBatchMessageIds,
                streamedPeelCounts = streamedPeelCounts,
            )
            val baseKey = "${entry.message.id}#b:${entry.batch.batchKey}"
            slices.forEachIndexed { sliceIdx, preparedSlice ->
                val isFirstSlice = sliceIdx == 0
                val isLastSlice = sliceIdx == slices.lastIndex
                val rowKey = if (preparedSlice.useBaseKey) baseKey else "$baseKey#s:${preparedSlice.suffixKey}"
                out.add(
                    ChatTimelineRow.AssistantBubble(
                        stableKey = rowKey,
                        messageIndex = entry.messageIndex,
                        messageId = entry.message.id,
                        turnHeadMessageId = headMsg.id,
                        bubblePosition = position,
                        openTop = !isFirstSlice,
                        openBottom = !isLastSlice,
                        slice = preparedSlice.slice,
                        isGreeting = isGreeting,
                        turnActive = turnActive,
                        isMessageActive = entry.isMessageActive,
                        contentType = preparedSlice.contentType,
                        gapAfter = if (isLastSlice) endGap else ChatRowGap.None,
                    ),
                )
            }
        }

        if (hasFooter) {
            out.add(
                ChatTimelineRow.TurnFooter(
                    stableKey = "${tailMsg.id}#ftr",
                    messageIndex = tailIdx + indexOffset,
                    messageId = tailMsg.id,
                    turnHeadMessageId = headMsg.id,
                    turnActive = turnActive,
                    isGreeting = isGreeting,
                    deliverables = deliverables,
                    copyableText = tailPres.turnCopyableText,
                    statsMessage = statsMessage,
                    gapAfter = ChatRowGap.TurnGap,
                ),
            )
        }

        idx = turnEnd + 1
    }

    if (out.isNotEmpty()) {
        val last = out[out.lastIndex]
        if (last.gapAfter != ChatRowGap.None) {
            out[out.lastIndex] = last.withGapAfter(ChatRowGap.None)
        }
    }
    out
}

private fun resolveTextArtifact(
    prepared: PreparedMessage,
    partIndex: Int,
    text: String,
    config: MessageDisplayConfig,
    isMessageActive: Boolean,
): MarkdownArtifact? {
    prepared.artifact(partIndex, text, config.latexEnabled)?.let { return it }
    if (!isMessageActive && text.length >= FallbackParseMinChars) {
        return parseToArtifactCached(text, config.latexEnabled)
    }
    return null
}

private fun resolvePrepared(
    message: ChatMessage,
    index: Int,
    totalCount: Int,
    newerCount: Int,
    preparedMessages: Map<String, PreparedMessage>,
    config: MessageDisplayConfig,
): PreparedMessage {
    val depth = totalCount - 1 - index + newerCount
    return preparedMessages[message.id]
        ?.takeIf { it.matchesDisplay(message, config.markdownEnabled) }
        ?: PreparedMessage.plain(message, config.markdownEnabled, config.latexEnabled, depth)
}

private inline fun <T> traceBuildRows(name: String, block: () -> T): T {
    val active = try {
        android.os.Trace.isEnabled()
    } catch (_: Throwable) {
        false
    }
    if (active) android.os.Trace.beginSection(name)
    return try {
        block()
    } finally {
        if (active) android.os.Trace.endSection()
    }
}
