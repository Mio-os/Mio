package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.ThinkingLevelSlider
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.R

// 配置区弹窗私有尺寸（集中声明，design/claude/ui-rules.md §3.7）
private val ToolsPillVPadding = 10.dp
private val ToolsPillGap = 12.dp
private val ToolsPillBorderWidth = 1.dp

/**
 * 思考档位弹窗（配置区「思考」行卡唤起）：滑条与助手思考子页同源（designsystem [ThinkingLevelSlider]，
 * §5 两次法则上提），拖档/点刻度即时写库生效（Room Flow 重发射 → 行卡副标题与子页滑条同步），
 * 弹窗不关可连续调档；「详细」= 收弹窗跳思考子页，「完成」= 只收弹窗。
 */
@Composable
internal fun ThinkingLevelDialog(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onMore: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_config_thinking_dialog_title)) },
        text = {
            ThinkingLevelSlider(
                labels = labels,
                selectedIndex = selectedIndex,
                onSelect = onSelect,
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_config_dialog_done))
            }
        },
        dismissButton = {
            TextButton(onClick = onMore) {
                Text(
                    text = stringResource(R.string.chat_config_thinking_more),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
    )
}

/**
 * 工具去向弹窗（配置区「工具」行卡唤起）：一行两枚胶囊按钮——左「本地工具」实心（primary 底 + onPrimary 字，
 * 对齐公共 CreateImportDialog「新建」Button）、右「MCP」描边（透明底 + primary 字 + outline 描边，对齐「导入」OutlinedButton），
 * 点击即收弹窗直跳当前助手对应纯开关页（旧页签合一页已退役，弹窗本身就是页签）。
 */
@Composable
internal fun ToolsChooserDialog(
    onLocalTools: () -> Unit,
    onMcp: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_config_tools)) },
        text = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ToolsPillGap),
            ) {
                // 左实心 = 对齐公共 CreateImportDialog「新建」Button（primary 底 + onPrimary 字）
                ToolsPill(
                    label = stringResource(R.string.chat_config_tools_local),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    onClick = onLocalTools,
                    modifier = Modifier.weight(1f),
                )
                // 右描边 = 对齐「导入」OutlinedButton（透明底 + primary 字 + outline 描边）
                ToolsPill(
                    label = stringResource(R.string.chat_config_tools_mcp),
                    containerColor = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.primary,
                    borderColor = MaterialTheme.colorScheme.outline,
                    onClick = onMcp,
                    modifier = Modifier.weight(1f),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_config_dialog_cancel))
            }
        },
    )
}

/**
 * 胶囊按钮：全圆角（RoundedCornerShape percent=50），底色/字色由调用方传，
 * [borderColor] 非空 = 描边胶囊（对齐 M3 OutlinedButton 形态）。
 */
@Composable
private fun ToolsPill(
    label: String,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    borderColor: Color? = null,
) {
    val shape = RoundedCornerShape(percent = 50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(containerColor)
            .then(if (borderColor != null) Modifier.border(ToolsPillBorderWidth, borderColor, shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(vertical = ToolsPillVPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = contentColor,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ConfigDialogsPreview() {
    MineChatTheme {
        Column(modifier = Modifier.padding(Dimens.spacingL)) {
            ThinkingLevelDialog(
                labels = listOf("关闭", "低", "中", "高"),
                selectedIndex = 2,
                onSelect = {},
                onMore = {},
                onDismiss = {},
            )
            ToolsChooserDialog(onLocalTools = {}, onMcp = {}, onDismiss = {})
        }
    }
}
