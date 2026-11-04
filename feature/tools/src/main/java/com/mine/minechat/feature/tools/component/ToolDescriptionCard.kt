package com.mine.minechat.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CursorFollowTextField
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 工具页「可编辑长文本」卡（本地工具详情 / MCP 工具清单 / Hanime1 Cookie 三处共用）。
 *
 * **形态刻意与角色卡 `CardField` 逐层同构**：`Card { Column { 标题; CursorFollowTextField } }`
 * ——自由容器（Card 只画背景与圆角，不参与测量策略），多行框拿到与角色卡页完全相同的
 * 父级约束与手势环境。
 *
 * ⚠ **硬约束：多行可编辑框不许放进 `CardGroup.item(supportingContent = …)`**：
 * 那一格是 M3 `ListItem` 的 supporting 槽，不是自由容器——整行套
 * `semantics(mergeDescendants = true)`（把可编辑框并进列表行语义）、文本样式被
 * `ProvideTextStyleFromToken` 改写、高度走「intrinsic 预判 + 两/三行档 + paddedLooseConstraints」
 * 的非自由测量路径。症状是**页面能滚、框内文字拖不动**，而同组件的角色卡页一直正常
 * （症状误导性极强：组件没坏，是宿主的槽不对）。
 *
 * 需要「标题 + 长文本编辑」的条目一律用本件，不要再往 `CardGroup` 的 supporting 里塞输入框。
 */
@Composable
internal fun ToolDescriptionCard(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    minLines: Int = 3,
    maxLines: Int = 6,
    /** 标题行尾槽（#67：本地工具详情页挂「常驻」开关）；null = 无尾件（其余两处共用本组件的形态不变）。 */
    titleTrailing: (@Composable () -> Unit)? = null,
) {
    Card(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            if (titleTrailing != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                    titleTrailing()
                }
            } else {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
            }
            if (hint != null) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            CursorFollowTextField(
                value = value,
                onValueChange = onValueChange,
                label = label,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Dimens.spacingXs),
                minLines = minLines,
                maxLines = maxLines,
                labelStyle = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ToolDescriptionCardPreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            ToolDescriptionCard(
                title = "moegirl_search",
                value = "搜索ACG、二次元、动漫、游戏相关条目 — 萌娘百科专用搜索",
                onValueChange = {},
                label = "描述",
            )
        }
    }
}
