package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import kotlin.math.roundToInt

// 空档名占位符（零字符串资源约定）
private const val EmptyLevelLabel = "—"

// 思考档位滑条（公共）：滑条按档位刻度离散吸附 + 档位圆点 + 档位名刻度标签，共用同一套横向落点；
// 视觉与几何全走 HollowSliderTrack（与连续滑条同一套轨道口径）；档位不足 2 个不渲染
@Composable
fun ThinkingLevelSlider(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (labels.size < 2) return
    // thumb/track 插槽只挂在 SliderState 重载上；位置传参 = (初始值, steps, valueRange)
    val sliderState = rememberSliderState(
        selectedIndex.toFloat(),
        labels.size - 2,
        0f..(labels.size - 1).toFloat(),
    )
    // 外部档位变化同步回滑条位置
    LaunchedEffect(selectedIndex) {
        val target = selectedIndex.toFloat()
        if (sliderState.value != target) sliderState.value = target
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Slider(
            state = sliderState,
            // state 重载下给了 onValueChange 内部就不再写 state.value，必须就地写回；
            // 写回走自动吸附落最近档位，再按整数档位回调外部
            onValueChange = { raw ->
                sliderState.value = raw
                val index = sliderState.value.roundToInt()
                if (index != selectedIndex) onSelect(index)
            },
            modifier = Modifier.fillMaxWidth(),
            thumb = { Spacer(modifier = Modifier.size(HollowThumbSize * 2)) },
            track = { trackState -> HollowSliderTrack(state = trackState, levelCount = labels.size) },
        )
        LevelTickLabels(labels = labels, selectedIndex = selectedIndex, onSelect = onSelect)
    }
}

// 档位名刻度行：每格等宽 weight(1f)，格内文字按刻度落点做像素级平移对齐环心
@Composable
private fun LevelTickLabels(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val density = LocalDensity.current
    val radius = with(density) { HollowThumbSize.toPx() } / 2f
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
                    // 首帧 rowWidth 未测到 → 不偏移，避免标签先跳一下再归位
                    modifier = Modifier.offset {
                        if (rowWidth <= 0f) {
                            IntOffset.Zero
                        } else {
                            val cellCenter = rowWidth * (index + 0.5f) / labels.size
                            val target = hollowTrackCenterX(
                                fraction = index / step,
                                sliderWidth = rowWidth,
                                radius = radius,
                            )
                            IntOffset((target - cellCenter).roundToInt(), 0)
                        }
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) {
                        MaterialTheme.textColors.link
                    } else {
                        MaterialTheme.textColors.secondary
                    },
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