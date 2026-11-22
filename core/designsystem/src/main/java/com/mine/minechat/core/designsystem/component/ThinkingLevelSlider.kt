package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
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
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import kotlin.math.roundToInt

// 空档名占位符（零字符串资源约定）
private const val EmptyLevelLabel = "—"
// 对齐 M3 Slider 默认轨道端帽圆心（16dp 轨道高的一半）
private val TrackEndInset = 8.dp

// 思考档位滑条（公共）：原生 M3 Slider 离散吸附 + 下方对齐刻度的档位名标签行；档位不足 2 个不渲染。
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
        Slider(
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

// 档位名刻度行：每格等宽 weight(1f) 保整格点按跳档，格内文字按刻度落点对齐轨道端点。
@Composable
private fun LevelTickLabels(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val density = LocalDensity.current
    val insetPx = with(density) { TrackEndInset.toPx() }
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
                    .padding(top = Dimens.spacingXs),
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
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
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
