package com.mine.mio.feature.chat.message

import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.parseToArtifactCached
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.pipeline.MessagePartBlock
import com.mine.mio.feature.chat.pipeline.PreparedMessage

private const val FallbackParseMinChars = 600

internal data class TurnBatchEntry(
    val messageIndex: Int,
    val message: ChatMessage,
    val prepared: PreparedMessage,
    val isMessageActive: Boolean,
    val batch: AssistantContentBatch,
)

internal data class PreparedSlice(
    val suffixKey: String?,
    val slice: AssistantBubbleSlice,
    val contentType: String,
    val useBaseKey: Boolean = false,
)

internal fun resolveTextArtifact(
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

// 流式超长文本批次零跳变前缀剥离：
// - 短回复保持 WholeBatch，并记录已展示的块数；
// - 跨过块数/字符门槛后，baseKey 保留前置已定稿短项与锚点已展示头块组（headBlockCount，绝不缩高截断 LazyColumn scrollOffset），
//   之后每冻结 1 块即按自身 stableKey 原位升格为独立切片，尾块组以自身首块 stableKey 命名并在下方顺序追加；
// - 锚点之后追加的新步骤正文若同样超长，按独立子 peelKey 以同口径原位无缝剥离，绝不坍缩回 WholeBatch；
// - 无论脱离读者停在头块组、中段切片还是尾块内，首次剥离、后续剥离与定稿原位升格均 0px 漂移、零闪烁。
internal fun buildStreamingPeeledSlices(
    entry: TurnBatchEntry,
    config: MessageDisplayConfig,
    streamedPeelStates: MutableMap<String, StreamedPeelState>?,
): List<PreparedSlice>? {
    val batch = entry.batch
    if (batch.items.isEmpty()) return null
    val peelKey = "${entry.message.id}#b:${batch.batchKey}"
    val prev = streamedPeelStates?.get(peelKey)

    if (prev?.itemPeelLocked == true) {
        return buildItemLockedPeeledSlices(
            headItemCount = prev.headItemCount,
            headHasReplyImage = prev.headHasReplyImage,
            entry = entry,
            config = config,
            peelKey = peelKey,
            streamedPeelStates = streamedPeelStates,
        )
    }

    val prevPeeled = prev?.takeIf { it.peelCount > 0 }
    if (prevPeeled != null) {
        val anchorIdx = if (prevPeeled.anchorEntryKey >= 0) {
            batch.items.indexOfFirst { (it as? AssistantBodyItem.Content)?.block?.entryKey == prevPeeled.anchorEntryKey }
                .takeIf { it >= 0 } ?: return null
        } else {
            0
        }
        val contentBlock = (batch.items[anchorIdx] as? AssistantBodyItem.Content)?.block ?: return null
        val textPart = contentBlock.part as? ChatMessagePart.Text ?: return null
        val anchorActive = entry.isMessageActive && anchorIdx == batch.items.lastIndex
        val artifact = resolveTextArtifact(entry.prepared, contentBlock.partIndex, textPart.content, config, anchorActive)
            ?: return null
        val blocks = artifact.stableBlocks
        if (blocks.size <= 1) return null
        val maxPeel = blocks.size - 1
        val headCount = prevPeeled.headBlockCount.coerceIn(1, maxPeel)
        val peelCount = if (anchorActive) {
            maxOf(prevPeeled.peelCount, artifact.frozenBlockCount).coerceIn(headCount, maxPeel)
        } else {
            prevPeeled.peelCount.coerceIn(headCount, maxPeel)
        }
        streamedPeelStates.put(
            peelKey,
            StreamedPeelState(
                headBlockCount = headCount,
                peelCount = peelCount,
                anchorEntryKey = contentBlock.entryKey,
                headItemCount = batch.items.size,
                itemPeelLocked = false,
            ),
        )
        return buildBlockPeeledSlices(
            anchorIdx = anchorIdx,
            contentBlock = contentBlock,
            artifact = artifact,
            headCount = headCount,
            peelCount = peelCount,
            entry = entry,
            config = config,
            peelKey = peelKey,
            streamedPeelStates = streamedPeelStates,
        )
    }

    if (!entry.isMessageActive) return null

    val anchorIdx = batch.items.lastIndex
    val tailBlock = (batch.items[anchorIdx] as? AssistantBodyItem.Content)?.block
    val tailText = tailBlock?.part as? ChatMessagePart.Text
    val tailArtifact = if (tailBlock != null && tailText != null) {
        resolveTextArtifact(entry.prepared, tailBlock.partIndex, tailText.content, config, isMessageActive = true)
    } else {
        null
    }
    val tailBlocks = tailArtifact?.stableBlocks.orEmpty()
    val tailEntryKey = tailBlock?.entryKey ?: -1

    // 1) 尾段单条超长：沿既有块级前缀剥离路径原位切分，首行保留前置短项 + 尾段头块（严格 0 缩高）。
    if (tailBlock != null && tailText != null && tailArtifact != null && tailBlocks.size > 1 &&
        meetsStreamingPeelThreshold(tailText.content.length, tailBlocks.size, tailArtifact.frozenBlockCount)
    ) {
        tryStartBlockPeel(
            anchorIdx = anchorIdx,
            contentBlock = tailBlock,
            artifact = tailArtifact,
            prev = prev,
            entry = entry,
            config = config,
            peelKey = peelKey,
            streamedPeelStates = streamedPeelStates,
        )?.let { return it }
    }

    // 2) 多步中等正文累计过阈：不放任多步会话死守单条巨型 WholeBatch，按既已展示边界无缩高剥离。
    val cumulative = if (batch.items.size > 1) {
        inspectCumulativeStreamingMetrics(entry, config, tailArtifact)
    } else {
        null
    }
    val hasUnpreparedText = cumulative?.hasUnpreparedText
        ?: (tailBlock != null && tailText != null && tailArtifact == null)

    if (cumulative != null && cumulative.meetsThreshold) {
        val prevItemCount = prev?.headItemCount ?: 0
        val canPeelReplyImageTail = prevItemCount == batch.items.size &&
            batch.replyImage != null &&
            prev?.headHasReplyImage != true
        if (prevItemCount in 1 until batch.items.size || prevItemCount == 0 || canPeelReplyImageTail) {
            val lockedHeadItems = if (prevItemCount in 1..batch.items.size) prevItemCount else 1
            val lockedHeadHasReplyImage = prevItemCount in 1..batch.items.size && prev?.headHasReplyImage == true
            streamedPeelStates?.put(
                peelKey,
                StreamedPeelState(
                    headBlockCount = 0,
                    peelCount = 0,
                    anchorEntryKey = -1,
                    headItemCount = lockedHeadItems,
                    itemPeelLocked = true,
                    headHasReplyImage = lockedHeadHasReplyImage,
                ),
            )
            return buildItemLockedPeeledSlices(
                headItemCount = lockedHeadItems,
                headHasReplyImage = lockedHeadHasReplyImage,
                entry = entry,
                config = config,
                peelKey = peelKey,
                streamedPeelStates = streamedPeelStates,
            )
        }
        // 尾项上一帧已在 WholeBatch 内且本帧继续增长：仅在尾项长出新块且可安全冻结切分时沿块边界剥离（严格 0 缩高）。
        if (tailBlock != null && tailArtifact != null && tailBlocks.size > 1 && tailArtifact.frozenBlockCount >= 1) {
            tryStartBlockPeel(
                anchorIdx = anchorIdx,
                contentBlock = tailBlock,
                artifact = tailArtifact,
                prev = prev,
                entry = entry,
                config = config,
                peelKey = peelKey,
                streamedPeelStates = streamedPeelStates,
            )?.let { return it }
        }
    }

    val recordedHeadBlockCount = if (tailBlock != null && tailText != null && tailArtifact == null) {
        prev?.takeIf { it.anchorEntryKey == tailEntryKey }?.headBlockCount ?: 0
    } else {
        tailBlocks.size
    }
    val preservedPrior = prev?.takeIf { hasUnpreparedText && it.headItemCount > 0 }
    streamedPeelStates?.put(
        peelKey,
        StreamedPeelState(
            headBlockCount = recordedHeadBlockCount,
            peelCount = 0,
            anchorEntryKey = tailEntryKey,
            headItemCount = preservedPrior?.headItemCount ?: batch.items.size,
            itemPeelLocked = false,
            headHasReplyImage = preservedPrior?.headHasReplyImage ?: (batch.replyImage != null),
        ),
    )
    return null
}

private data class CumulativeStreamingMetrics(
    val meetsThreshold: Boolean,
    val hasUnpreparedText: Boolean,
)

private fun tryStartBlockPeel(
    anchorIdx: Int,
    contentBlock: MessagePartBlock.ContentBlock,
    artifact: MarkdownArtifact,
    prev: StreamedPeelState?,
    entry: TurnBatchEntry,
    config: MessageDisplayConfig,
    peelKey: String,
    streamedPeelStates: MutableMap<String, StreamedPeelState>?,
): List<PreparedSlice>? {
    val maxPeel = artifact.stableBlocks.size - 1
    if (maxPeel < 1) return null
    val prevForSame = prev?.takeIf { it.anchorEntryKey == contentBlock.entryKey && it.headBlockCount > 0 }
    // 严格 0px 缩高不变量：若本锚点此前已在 baseKey 展示 headBlockCount 块，必须在下方长出至少 1 个新块后才允许切分。
    if (prevForSame != null && prevForSame.headBlockCount > maxPeel) return null
    val lockedHead = prevForSame?.headBlockCount ?: StreamingSliceMinBlocks
    val headCount = lockedHead.coerceIn(1, maxPeel)
    val peelCount = maxOf(headCount, artifact.frozenBlockCount).coerceIn(headCount, maxPeel)
    streamedPeelStates?.put(
        peelKey,
        StreamedPeelState(
            headBlockCount = headCount,
            peelCount = peelCount,
            anchorEntryKey = contentBlock.entryKey,
            headItemCount = entry.batch.items.size,
            itemPeelLocked = false,
            headHasReplyImage = false,
        ),
    )
    return buildBlockPeeledSlices(
        anchorIdx = anchorIdx,
        contentBlock = contentBlock,
        artifact = artifact,
        headCount = headCount,
        peelCount = peelCount,
        entry = entry,
        config = config,
        peelKey = peelKey,
        streamedPeelStates = streamedPeelStates,
    )
}

private fun inspectCumulativeStreamingMetrics(
    entry: TurnBatchEntry,
    config: MessageDisplayConfig,
    tailArtifact: MarkdownArtifact?,
): CumulativeStreamingMetrics {
    val batch = entry.batch
    var cumBlocks = 0
    var cumChars = 0
    var hasUnpreparedText = false
    for (idx in batch.items.indices) {
        val item = batch.items[idx]
        val block = (item as? AssistantBodyItem.Content)?.block
        val textPart = block?.part as? ChatMessagePart.Text
        if (block != null && textPart != null) {
            cumChars += textPart.content.length
            val isTail = idx == batch.items.lastIndex
            val artifact = if (isTail) {
                tailArtifact
            } else {
                resolveTextArtifact(entry.prepared, block.partIndex, textPart.content, config, isMessageActive = false)
            }
            if (artifact == null) hasUnpreparedText = true
            cumBlocks += artifact?.stableBlocks?.size?.takeIf { it > 0 } ?: 1
        } else {
            cumBlocks += NonTextSliceBlockWeight
        }
    }
    if (batch.replyImage != null) {
        cumBlocks += NonTextSliceBlockWeight
    }
    return CumulativeStreamingMetrics(
        meetsThreshold = cumBlocks > StreamingSliceMinBlocks || cumChars >= StreamingSliceMinChars,
        hasUnpreparedText = hasUnpreparedText,
    )
}

private fun buildItemLockedPeeledSlices(
    headItemCount: Int,
    headHasReplyImage: Boolean,
    entry: TurnBatchEntry,
    config: MessageDisplayConfig,
    peelKey: String,
    streamedPeelStates: MutableMap<String, StreamedPeelState>?,
): List<PreparedSlice>? {
    val batch = entry.batch
    val safeHead = headItemCount.coerceIn(1, batch.items.size)
    if (safeHead >= batch.items.size && (batch.replyImage == null || headHasReplyImage)) return null
    val out = ArrayList<PreparedSlice>((batch.items.size - safeHead) + 2)
    // 首行以相同 baseKey、WholeBatch 切片类型与 assistant_bubble_rich 钉住既有前序项（含已在头内的原图），零子树重建、零缩高。
    out.add(
        PreparedSlice(
            suffixKey = null,
            slice = AssistantBubbleSlice.WholeBatch(
                items = batch.items.subList(0, safeHead).toList(),
                replyImage = if (headHasReplyImage) batch.replyImage else null,
            ),
            contentType = "assistant_bubble_rich",
            useBaseKey = true,
        ),
    )
    for (idx in safeHead until batch.items.size) {
        appendTrailingStreamingItem(
            out = out,
            item = batch.items[idx],
            isTailItem = idx == batch.items.lastIndex,
            entry = entry,
            config = config,
            peelKey = peelKey,
            streamedPeelStates = streamedPeelStates,
        )
    }
    if (batch.replyImage != null && !headHasReplyImage) {
        out.add(
            PreparedSlice(
                suffixKey = "tail:ri",
                slice = AssistantBubbleSlice.AuxiliaryItems(emptyList(), batch.replyImage),
                contentType = "assistant_bubble_aux",
                useBaseKey = false,
            ),
        )
    }
    return out
}

private fun buildBlockPeeledSlices(
    anchorIdx: Int,
    contentBlock: MessagePartBlock.ContentBlock,
    artifact: MarkdownArtifact,
    headCount: Int,
    peelCount: Int,
    entry: TurnBatchEntry,
    config: MessageDisplayConfig,
    peelKey: String,
    streamedPeelStates: MutableMap<String, StreamedPeelState>?,
): List<PreparedSlice> {
    val batch = entry.batch
    val blocks = artifact.stableBlocks
    val leadingItems = if (anchorIdx > 0) batch.items.subList(0, anchorIdx).toList() else emptyList()
    val out = ArrayList<PreparedSlice>((peelCount - headCount) + (batch.items.size - anchorIdx) + 2)
    // 首行保留前置短项 + 锚点已展示头块（与剥离前 WholeBatch 高度一致），杜绝首次剥离缩高截断 scrollOffset 或重建槽位。
    out.add(
        PreparedSlice(
            suffixKey = null,
            slice = AssistantBubbleSlice.MarkdownBlocks(
                partIndex = contentBlock.partIndex,
                artifact = artifact,
                startIndex = 0,
                blocks = blocks.subList(0, headCount).toList(),
                leadingItems = leadingItems,
            ),
            contentType = "assistant_bubble_rich",
            useBaseKey = true,
        ),
    )
    appendPeeledBlockSlices(out, contentBlock.entryKey, contentBlock.partIndex, artifact, headCount, peelCount)
    // 已剥离锚点之后新增的后续步骤项顺序追加在下方（超长流式尾段同样原位无缝剥离，绝不坍缩回 WholeBatch）。
    for (idx in (anchorIdx + 1) until batch.items.size) {
        appendTrailingStreamingItem(
            out = out,
            item = batch.items[idx],
            isTailItem = idx == batch.items.lastIndex,
            entry = entry,
            config = config,
            peelKey = peelKey,
            streamedPeelStates = streamedPeelStates,
        )
    }
    if (batch.replyImage != null) {
        out.add(
            PreparedSlice(
                suffixKey = "tail:ri",
                slice = AssistantBubbleSlice.AuxiliaryItems(emptyList(), batch.replyImage),
                contentType = "assistant_bubble_aux",
                useBaseKey = false,
            ),
        )
    }
    return out
}

private fun meetsStreamingPeelThreshold(charLen: Int, blockCount: Int, frozenBlockCount: Int): Boolean {
    val minFrozenToStart = StreamingSliceMinBlocks - StreamingTailKeepFrozenBlocks
    val byBlocks = blockCount > StreamingSliceMinBlocks && frozenBlockCount >= minFrozenToStart
    val byChars = charLen >= StreamingSliceMinChars &&
        blockCount > StreamingSliceMinBlocksForChars &&
        frozenBlockCount >= StreamingTailKeepFrozenBlocks
    return byBlocks || byChars
}

private fun appendPeeledBlockSlices(
    out: MutableList<PreparedSlice>,
    entryKey: Int,
    partIndex: Int,
    artifact: MarkdownArtifact,
    headCount: Int,
    peelCount: Int,
) {
    val blocks = artifact.stableBlocks
    // 剥离单块与尾块组统一使用 entryKey（抗落库剔除空白 Text 导致的 partIndex 前移）与 MarkdownBlocks + assistant_bubble_rich，
    // 确保尾块首块（如表格/代码块）冻结升格为独立切片或落库原位升格时 key、contentType 与组合子树均零销毁重建。
    for (i in headCount until peelCount) {
        val block = blocks[i]
        out.add(
            PreparedSlice(
                suffixKey = "e$entryKey:${block.stableKey}",
                slice = AssistantBubbleSlice.MarkdownBlocks(
                    partIndex = partIndex,
                    artifact = artifact,
                    startIndex = i,
                    blocks = listOf(block),
                ),
                contentType = "assistant_bubble_rich",
                useBaseKey = false,
            ),
        )
    }
    // 尾块组以首块 stableKey + entryKey 命名：后续剥离把首块升格为独立切片时保持相同 key、contentType 与下标。
    out.add(
        PreparedSlice(
            suffixKey = "e$entryKey:${blocks[peelCount].stableKey}",
            slice = AssistantBubbleSlice.MarkdownBlocks(
                partIndex = partIndex,
                artifact = artifact,
                startIndex = peelCount,
                blocks = blocks.subList(peelCount, blocks.size).toList(),
            ),
            contentType = "assistant_bubble_rich",
            useBaseKey = false,
        ),
    )
}

private fun appendTrailingStreamingItem(
    out: MutableList<PreparedSlice>,
    item: AssistantBodyItem,
    isTailItem: Boolean,
    entry: TurnBatchEntry,
    config: MessageDisplayConfig,
    peelKey: String,
    streamedPeelStates: MutableMap<String, StreamedPeelState>?,
) {
    val itemKey = when (item) {
        is AssistantBodyItem.Content -> "c${item.block.entryKey}"
        is AssistantBodyItem.MediaTool -> "m:${item.key}"
    }
    val tailSuffix = "tail:$itemKey"
    val contentBlock = (item as? AssistantBodyItem.Content)?.block
    val textPart = contentBlock?.part as? ChatMessagePart.Text
    if (contentBlock != null && textPart != null) {
        val subActive = entry.isMessageActive && isTailItem
        val artifact = resolveTextArtifact(entry.prepared, contentBlock.partIndex, textPart.content, config, subActive)
        val blocks = artifact?.stableBlocks.orEmpty()
        if (artifact != null && blocks.size > 1) {
            val subKey = "$peelKey#e${contentBlock.entryKey}"
            val subPrev = streamedPeelStates?.get(subKey)
            val subPrevPeeled = subPrev?.takeIf { it.peelCount > 0 }
            val maxPeel = blocks.size - 1
            val subHeadCount: Int?
            val subPeelCount: Int?
            if (subPrevPeeled != null) {
                subHeadCount = subPrevPeeled.headBlockCount.coerceIn(1, maxPeel)
                subPeelCount = if (subActive) {
                    maxOf(subPrevPeeled.peelCount, artifact.frozenBlockCount).coerceIn(subHeadCount, maxPeel)
                } else {
                    subPrevPeeled.peelCount.coerceIn(subHeadCount, maxPeel)
                }
            } else if (subActive && meetsStreamingPeelThreshold(textPart.content.length, blocks.size, artifact.frozenBlockCount)) {
                val prevSubHead = subPrev?.headBlockCount?.takeIf { it > 0 }
                if (prevSubHead != null && prevSubHead > maxPeel) {
                    subHeadCount = null
                    subPeelCount = null
                } else {
                    val lockedHead = prevSubHead ?: StreamingSliceMinBlocks
                    subHeadCount = lockedHead.coerceIn(1, maxPeel)
                    subPeelCount = maxOf(subHeadCount, artifact.frozenBlockCount).coerceIn(subHeadCount, maxPeel)
                }
            } else {
                if (subActive) {
                    streamedPeelStates?.put(
                        subKey,
                        StreamedPeelState(headBlockCount = blocks.size, peelCount = 0, anchorEntryKey = contentBlock.entryKey),
                    )
                }
                subHeadCount = null
                subPeelCount = null
            }
            if (subHeadCount != null && subPeelCount != null) {
                streamedPeelStates?.put(
                    subKey,
                    StreamedPeelState(headBlockCount = subHeadCount, peelCount = subPeelCount, anchorEntryKey = contentBlock.entryKey),
                )
                // 后段首行沿用 tailSuffix 与 assistant_bubble_rich，保证后段从未剥离升格为多切片时零缩高与零重建。
                out.add(
                    PreparedSlice(
                        suffixKey = tailSuffix,
                        slice = AssistantBubbleSlice.MarkdownBlocks(
                            partIndex = contentBlock.partIndex,
                            artifact = artifact,
                            startIndex = 0,
                            blocks = blocks.subList(0, subHeadCount).toList(),
                        ),
                        contentType = "assistant_bubble_rich",
                        useBaseKey = false,
                    ),
                )
                appendPeeledBlockSlices(out, contentBlock.entryKey, contentBlock.partIndex, artifact, subHeadCount, subPeelCount)
                return
            }
        }
    }
    out.add(
        PreparedSlice(
            suffixKey = tailSuffix,
            slice = AssistantBubbleSlice.AuxiliaryItems(listOf(item), null),
            contentType = "assistant_bubble_rich",
            useBaseKey = false,
        ),
    )
}
