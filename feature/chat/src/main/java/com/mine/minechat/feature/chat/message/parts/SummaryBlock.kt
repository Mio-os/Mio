package com.mine.minechat.feature.chat.message.parts

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.task.CompressionBudget
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.LocalListAnchor
import com.mine.minechat.feature.chat.message.rememberReadingToken
import dev.chrisbanes.haze.HazeState

// 摘要卡私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7；与思考卡同族）
private val SummaryCardShape = RoundedCornerShape(16.dp)
private val SummaryHorizontalPadding = 12.dp
private val SummaryVerticalPadding = 8.dp
private val SummaryIconSize = 16.dp
private val SummaryIconGap = 8.dp

/**
 * 上下文压缩**摘要卡**（阶段 4 落地；方案 §4.1 好处 ④「渲染成专用卡片」的一期形态）。
 *
 * 摘要行是链上一张卡：`role = Assistant` 的真消息行，唯一 part 是 [ChatMessagePart.Summary]。
 * 卡片默认**收起**（只露「图标 + 上下文摘要 + 体量 + 箭头」两行）——摘要动辄上千 token，
 * 默认铺开会把时间线压垮；点标题行展开看全文。收起不是隐藏：标题行恒显，链上「这里发生过一次折叠」始终可见。
 *
 * ⚠ **本卡只读**：编辑 / 重压 / 展开（回退）是二期（方案 §11 未采纳项），本卡不是任何写操作的入口。
 * 尤其**不得**给它接删除 —— 摘要行走 `delete(messageId)` 会 CASCADE 掉折叠点之后的**整段对话**（方案 §12 🔴，
 * 操作行的对应特判见 `MessageActions`）。
 */
@Composable
internal fun SummaryBlock(
    part: ChatMessagePart.Summary,
    config: MessageDisplayConfig,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    // rememberSaveable 会在进程重启/旋屏后把「上次开着」恢复成 true —— 那不是本进程的用户动作，
    // 不能据此注册读位（否则流式跟随被无声停掉）。只有用户点过（userToggled）才计入。
    var userToggled by remember { mutableStateOf(false) }
    // 展开正文 = 用户读位电平（流式期不被下一 chunk 的 Pin 拽走）
    rememberReadingToken(active = expanded && userToggled, listAnchor = LocalListAnchor.current)
    val haze = config.hazeState
    val style = surfaceStylePack(config.glassBlur && haze != null).summary.respectMessageSurface()
    Surface(
        shape = SummaryCardShape,
        // 填充/描边全由 Modifier.surface 收口，Surface 只做壳
        color = Color.Transparent,
        // 显式 contentColor：透明壳时 contentColorFor 推导不出 onSurface，正文会变黑
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxWidth()
            .surface(style, SummaryCardShape, haze),
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = SummaryHorizontalPadding, vertical = SummaryVerticalPadding)
                .animateContentSize(),
        ) {
            SummaryHeaderRow(
                part = part,
                expanded = expanded,
                onToggle = {
                    userToggled = true
                    expanded = !expanded
                },
            )
            if (expanded) {
                TextPart(
                    part.content,
                    modifier = Modifier.padding(start = SummaryIconSize + SummaryIconGap, top = Dimens.spacingS),
                    blur = config.glassBlur,
                    hazeState = haze,
                    markdownEnabled = config.markdownEnabled,
                    latexEnabled = config.latexEnabled,
                    htmlEnabled = config.htmlEnabled,
                )
            }
        }
    }
}

/** 标题行（整行可点 = 展开/收起）+ 常显的一行说明：摘要占多大、以及「模型从此处起读」这件事。 */
@Composable
private fun SummaryHeaderRow(part: ChatMessagePart.Summary, expanded: Boolean, onToggle: () -> Unit) {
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
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .weight(1f)
                .padding(start = SummaryIconGap),
        )
        Text(
            text = stringResource(R.string.chat_summary_tokens, CompressionBudget.estimateTokens(part.content)),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = SummaryIconSize + SummaryIconGap, top = Dimens.spacingXs),
    )
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun SummaryBlockPreview() {
    MineChatTheme {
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