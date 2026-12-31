package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.textColors
import kotlin.math.roundToInt

// 空档名占位符（零字符串资源约定）
private const val EmptyLevelLabel = "—"

// 思考档位滑条（B 类纯业务模板）：MioSlider 离散吸附 + 下方对齐刻度的档位名标签行；档位不足 2 个不渲染。
@Composable
fun ThinkingLevelSlider(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (labels.size < 2) return
    val clamped = selectedIndex.coerceIn(0, labels.lastIndex)
    Column(modifier = modifier.fillMaxWidth()) {
        MioSlider(
            value = clamped.toFloat(),
            onValueChange = { raw ->
                val index = raw.roundToInt().coerceIn(0, labels.lastIndex)
                if (index != clamped) onSelect(index)
            },
            valueRange = 0f..labels.lastIndex.toFloat(),
            steps = labels.size - 2,
            modifier = Modifier.fillMaxWidth(),
        )
        LevelTickLabels(labels = labels, selectedIndex = clamped, onSelect = onSelect)
    }
}

@Composable
private fun LevelTickLabels(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val density = LocalDensity.current
    val spacing = MaterialTheme.mioSpacing
    val insetPx = with(density) { spacing.s.toPx() }
    var rowWidth by remember { mutableFloatStateOf(0f) }
    val step = (labels.size - 1).toFloat()
    Row(modifier = Modifier.fillMaxWidth().onSizeChanged { rowWidth = it.width.toFloat() }) {
        labels.forEachIndexed { index, raw ->
            val label = raw.trim().ifEmpty { EmptyLevelLabel }
            val active = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(index) }
                    .padding(top = spacing.xs),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    modifier = Modifier.offset {
                        if (rowWidth <= insetPx * 2f) {
                            IntOffset.Zero
                        } else {
                            val cellCenter = rowWidth * (index + 0.5f) / labels.size
                            val target = insetPx + (index / step) * (rowWidth - insetPx * 2f)
                            IntOffset((target - cellCenter).roundToInt(), 0)
                        }
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) MaterialTheme.textColors.link else MaterialTheme.textColors.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ThinkingLevelSliderPreview() {
    MioTheme {
        val spacing = MaterialTheme.mioSpacing
        Column(
            modifier = Modifier.padding(spacing.l),
            verticalArrangement = Arrangement.spacedBy(spacing.l),
        ) {
            listOf(0, 1, 2, 3).forEach { selected ->
                ThinkingLevelSlider(
                    labels = listOf("关闭", "低", "中", "高"),
                    selectedIndex = selected,
                    onSelect = {},
                )
            }
            ThinkingLevelSlider(labels = listOf("", "低", "高"), selectedIndex = 1, onSelect = {})
            ThinkingLevelSlider(labels = listOf("关闭"), selectedIndex = 0, onSelect = {})
        }
    }
}
