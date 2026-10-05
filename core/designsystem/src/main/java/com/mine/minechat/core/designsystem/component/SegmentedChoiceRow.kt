package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MultiChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * M3 分段按钮单选行（泛型）：全 App「N 选 1」分段框唯一实现——提供商类型 / MCP 传输 /
 * 模型类型 / 主题色彩模式 / 配色方案 等 7 处手写副本按两次法则收编于此。
 * 统一视觉约定：选中不打勾、仅高亮（icon 置空）；宽度固定占满一行。
 * [label] 为 composable lambda，各模块自带文案来源（stringResource / 枚举名）。
 * 注意与 [SegmentTabRow]（自绘胶囊页签，条目编辑页用）是两个家族，不混用。
 */
@Composable
fun <T> SegmentedChoiceRow(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (T) -> String,
) {
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                icon = {},
                label = { Text(label(option)) },
                selected = option == selected,
                onClick = { onSelect(option) },
            )
        }
    }
}

/**
 * M3 分段按钮多选行（泛型）：与 [SegmentedChoiceRow] 同家族——模型模态 / 能力两处副本收编。
 * [selected] 为选中集合，每段勾选态经 [onToggle] 回传；同样不打勾、仅高亮。
 */
@Composable
fun <T> SegmentedMultiChoiceRow(
    options: List<T>,
    selected: Set<T>,
    onToggle: (T, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (T) -> String,
) {
    MultiChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                checked = option in selected,
                onCheckedChange = { onToggle(option, it) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                icon = {},
                label = { Text(label(option)) },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SegmentedChoiceRowPreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            var single by remember { mutableStateOf("OpenAI 兼容") }
            SegmentedChoiceRow(
                options = listOf("OpenAI 兼容", "Google", "Claude"),
                selected = single,
                onSelect = { single = it },
                label = { it },
            )
            var multi by remember { mutableStateOf(setOf("文本")) }
            SegmentedMultiChoiceRow(
                options = listOf("文本", "图像"),
                selected = multi,
                onToggle = { v, on -> multi = if (on) multi + v else multi - v },
                label = { it },
            )
        }
    }
}
