package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.contentui.render.LocalContentViewport
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.respectMessageSurface
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.ViewportClampedGlassSurface
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.task.CompressionBudget
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.InlineNonBodyContent
import com.mine.mio.feature.chat.message.LocalReadPart
import com.mine.mio.feature.chat.message.LocalSummaryExpansionState
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.LocalListAnchor
import com.mine.mio.core.designsystem.theme.mioSpacing

// 摘要卡私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7；与思考卡同族）
private val SummaryCardCornerRadius = 16.dp
private val SummaryHorizontalPadding = 12.dp
private val SummaryVerticalPadding = 8.dp
private val SummaryIconSize = 16.dp
private val SummaryIconGap = 8.dp

@Composable
internal fun rememberSummaryExpanded(
    summaryKey: String,
    fallback: () -> Boolean,
): Boolean {
    val expansionState = LocalSummaryExpansionState.current
    // SnapshotStateMap 共享单一 StateRecord：通过 derivedStateOf 截断无关 key 写入，避免切换一张摘要卡引发同屏全部摘要卡重组。
    val expanded by remember(expansionState, summaryKey) {
        derivedStateOf { expansionState?.isExpanded(summaryKey) ?: fallback() }
    }
    return expanded
}

// 上下文压缩摘要卡：默认收起只露标题行、点开看全文；支持通过专用 unfoldSummary 恢复原文（严禁走普通 delete）。
@Composable
internal fun SummaryBlock(
    part: ChatMessagePart.Summary,
    config: MessageDisplayConfig,
    modifier: Modifier = Modifier,
    preparedArtifact: MarkdownArtifact? = null,
    onUnfold: (() -> Unit)? = null,
) {
    val readPart = LocalReadPart.current
    val summaryKey = remember(readPart, part.foldedFromId, part.foldedToId, part.createdAt) {
        "${readPart?.message.orEmpty()}:${readPart?.part ?: -1}:${part.foldedFromId}:${part.foldedToId}:${part.createdAt}"
    }
    val expansionState = LocalSummaryExpansionState.current
    var localExpanded by remember(summaryKey) { mutableStateOf(false) }
    val expanded = rememberSummaryExpanded(summaryKey) { localExpanded }
    val anchor = LocalListAnchor.current
    val haze = config.hazeState
    val summaryShape = LocalMioStyleKit.current.shapes.shapeFor(SummaryCardCornerRadius)
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.Summary, haze).respectMessageSurface()
    val viewport = LocalContentViewport.current
    val viewportBounds = remember(viewport) { viewport?.let { vp -> { vp.boundsInWindow() } } }
    // 摘要卡展开后可渲染任意高度多段 Markdown 正文，必须沿用 ViewportClampedGlassSurface 保持视口切片与前景 RenderNode 隔离。
    ViewportClampedGlassSurface(
        style = style,
        shape = summaryShape,
        hazeState = haze,
        viewportBounds = viewportBounds,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = SummaryHorizontalPadding, vertical = SummaryVerticalPadding)
                .animateContentSize(),
        ) {
            InlineNonBodyContent {
                SummaryHeaderRow(
                    part = part,
                    expanded = expanded,
                    onToggle = {
                        if (!expanded) anchor?.enterReading()
                        if (expansionState != null) {
                            expansionState.toggle(summaryKey)
                        } else {
                            localExpanded = !localExpanded
                        }
                    },
                    onUnfold = onUnfold,
                )
            }
            if (expanded) {
                TextPart(
                    part.content,
                    modifier = Modifier.padding(start = SummaryIconSize + SummaryIconGap, top = Dimens.spacingS),
                    hazeState = haze,
                    markdownEnabled = config.markdownEnabled,
                    latexEnabled = config.latexEnabled,
                    htmlEnabled = config.htmlEnabled,
                    preparedArtifact = preparedArtifact,
                )
            }
        }
    }
}

// 标题行（整行可点 = 展开/收起）+ 常显的一行说明：摘要体量与「模型从此处起读」。
@Composable
private fun SummaryHeaderRow(
    part: ChatMessagePart.Summary,
    expanded: Boolean,
    onToggle: () -> Unit,
    onUnfold: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = AppIcons.Settings_ContextCompress,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(SummaryIconSize),
        )
        Text(
            text = stringResource(R.string.chat_summary_title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.textColors.link,
            modifier = Modifier
                .weight(1f)
                .padding(start = SummaryIconGap),
        )
        if (onUnfold != null) {
            Text(
                text = stringResource(R.string.chat_summary_unfold),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.link,
                modifier = Modifier
                    .padding(end = SummaryIconGap)
                    .clip(MaterialTheme.shapes.small)
                    .clickable(onClick = onUnfold)
                    .padding(horizontal = MaterialTheme.mioSpacing.sm, vertical = MaterialTheme.mioSpacing.xxs),
            )
        }
        Text(
            text = stringResource(R.string.chat_summary_tokens, CompressionBudget.estimateTokens(part.content)),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.textColors.secondary,
        )
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = stringResource(
                if (expanded) R.string.chat_summary_collapse else R.string.chat_summary_expand,
            ),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(start = SummaryIconGap)
                .size(SummaryIconSize)
                .rotate(if (expanded) -90f else 90f),
        )
    }
    Text(
        text = stringResource(R.string.chat_summary_hint),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.textColors.secondary,
        modifier = Modifier.padding(start = SummaryIconSize + SummaryIconGap, top = Dimens.spacingXs),
    )
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun SummaryBlockPreview() {
    MioTheme {
        Column(modifier = Modifier.padding(Dimens.spacingL)) {
            SummaryBlock(
                part = ChatMessagePart.Summary(
                    content = "两人在雨夜的站台相遇，她说自己刚从北边回来。约定明早在旧书店碰头，" +
                        "但谁也没提那把伞还留在长椅上。",
                    foldedFromId = "m1",
                    foldedToId = "m42",
                    createdAt = 1_700_000_000_000L,
                ),
                config = MessageDisplayConfig(),
            )
        }
    }
}
