package com.mine.mio.core.designsystem.component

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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme

// M3 分段按钮单选行（泛型）：全 App「N 选 1」分段框唯一实现；
// 选中不打勾、仅高亮；与 SegmentTabRow（自绘胶囊页签）是两个家族，不混用
@Composable
fun <T> SegmentedChoiceRow(
    options: List<T>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    selectable: (T) -> Boolean = { true },
    label: @Composable (T) -> String,
) {
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                icon = {},
                label = {
                    Text(
                        text = label(option),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                selected = option == selected,
                enabled = selectable(option),
                onClick = { onSelect(option) },
            )
        }
    }
}

// M3 分段按钮多选行（泛型）：与单选行同家族，每段勾选态经 onToggle 回传；同样不打勾、仅高亮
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
                label = {
                    Text(
                        text = label(option),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SegmentedChoiceRowPreview() {
    MioTheme {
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
