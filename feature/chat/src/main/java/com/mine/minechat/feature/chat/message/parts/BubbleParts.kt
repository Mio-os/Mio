package com.mine.minechat.feature.chat.message.parts

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.ProvideRichContentContext
import com.mine.minechat.feature.chat.message.parts.respectMessageSurface

// 新消息体渲染器（2026-11-08 拍板）：助手 = 唯一外壳气泡装全部——过程折叠行 + 正文直排交替，
// 正文/成果一律不折；用户消息走旧分派原样（无思考/工具）。旧渲染路径（MessagePartBlocks/
// ThinkingBlock/FoldedBoxCard）保留待观感确认后统一退役。

// 助手气泡垂直内边距（同旧 AssistantBodyBubble；收窄流式首 chunk 首帧预算）
private val BubbleVerticalPadding = 10.dp
// 气泡内块间行距（折叠行 ↔ 正文）
private val BubbleBlockSpacing = 6.dp

@Composable
internal fun BubbleParts(
    renderParts: List<ChatMessagePart>,
    isUser: Boolean,
    config: MessageDisplayConfig,
    messageId: String,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(renderParts) { renderParts.groupMessageParts() }
    if (isUser) {
        // 用户消息无过程段：逐块走旧分派（正文气泡/附件渲染原样保留）
        blocks.forEach { block -> key(block.foldKey()) { PartBlockItem(block, isUser, config, messageId) } }
        return
    }
    val haze = config.hazeState
    val style = surfaceStylePack(config.glassBlur && haze != null).assistantBubble.respectMessageSurface()
    val shape = RoundedCornerShape(16.dp)
    Surface(
        shape = shape,
        // 填充/描边全由 Modifier.surface 收口，Surface 只做壳（同旧气泡写法）
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.surface(style, shape, haze),
    ) {
        // 高度动画住圆角 Surface 内侧（§3.9）：流式增长/折叠行展开都在这一处摊平。
        // 硬弹簧：折叠行大增量时外壳几乎直通（只剩 RevealBox 一层动画，防双弹簧串联的软弹观感），
        // 流式小增量照旧平滑。
        Column(
            modifier = Modifier
                .padding(horizontal = Dimens.spacingM, vertical = BubbleVerticalPadding)
                .animateContentSize(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessHigh)),
            verticalArrangement = Arrangement.spacedBy(BubbleBlockSpacing),
        ) {
            blocks.forEach { block ->
                key(block.foldKey()) {
                    when (block) {
                        is MessagePartBlock.ThinkingBlock -> ProcessFoldRow(block.steps)
                        is MessagePartBlock.ContentBlock -> AssistantContentBlock(block, config, messageId)
                    }
                }
            }
        }
    }
}

// 助手内容块分派：正文直排（无二级气泡）；交付卡不进消息流（交付栏统一渲染）
@Composable
private fun AssistantContentBlock(block: MessagePartBlock.ContentBlock, config: MessageDisplayConfig, messageId: String) {
    ProvideRichContentContext(
        messageId, block.partIndex, config.mermaidEnabled, config.richHtmlEnabled,
    ) {
        when (val part = block.part) {
            is ChatMessagePart.Text -> TextPart(
                part.content,
                blur = config.glassBlur,
                hazeState = config.hazeState,
                markdownEnabled = config.markdownEnabled,
                latexEnabled = config.latexEnabled,
                htmlEnabled = config.htmlEnabled,
            )
            is ChatMessagePart.Image -> ImageAttachment(part.url)
            is ChatMessagePart.Document -> DocumentAttachment(part.fileName)
            is ChatMessagePart.Summary -> SummaryBlock(part, config)
            is ChatMessagePart.Deliverable -> Unit
            else -> Unit
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun BubblePartsPreview() {
    MaterialTheme {
        Column(Modifier.padding(12.dp)) {
            BubbleParts(
                renderParts = listOf(
                    ChatMessagePart.Thinking("先拆解一下……", createdAt = 1_700_000_000_000L, finishedAt = 1_700_000_004_500L),
                    ChatMessagePart.Tool("web_search", "搜索结果……"),
                    ChatMessagePart.Text("这段代码主要有**一个空指针风险**。"),
                    ChatMessagePart.Deliverable(
                        path = "file:///data/report.json",
                        description = "本周统计报表",
                    ),
                ),
                isUser = false,
                config = MessageDisplayConfig(),
                messageId = "a1",
            )
        }
    }
}
