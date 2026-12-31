package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

/** 分段单选行（泛型 · 全 App「N 选 1」分段框唯一插槽），委托当前 [LocalMioStyleKit] 的 `controlRenderer`。 */
@Composable
fun <T> SegmentedChoiceRow(
    options: List<T>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    fullWidth: Boolean = true,
    selectable: (T) -> Boolean = { true },
    label: @Composable (T) -> String,
) {
    LocalMioStyleKit.current.controlRenderer.SingleChoiceSegmented(
        options = options,
        selected = selected,
        onSelect = onSelect,
        modifier = modifier,
        fullWidth = fullWidth,
        selectable = selectable,
        label = label,
    )
}

/** 分段多选行（泛型 · 与单选行共用当前 [LocalMioStyleKit] 的 `controlRenderer` 插槽）。 */
@Composable
fun <T> SegmentedMultiChoiceRow(
    options: List<T>,
    selected: Set<T>,
    onToggle: (T, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (T) -> String,
) {
    LocalMioStyleKit.current.controlRenderer.MultiChoiceSegmented(
        options = options,
        selected = selected,
        onToggle = onToggle,
        modifier = modifier,
        label = label,
    )
}

@Preview(showBackground = true)
@Composable
private fun SegmentedChoiceRowPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(MaterialTheme.mioSpacing.l),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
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
