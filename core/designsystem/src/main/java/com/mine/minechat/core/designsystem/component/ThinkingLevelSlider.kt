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
import kotlin.math.roundToInt

/** 空档名占位符（零字符串资源约定，与调用方传入的档名文案无关） */
private const val EmptyLevelLabel = "—"

/**
 * 思考档位滑条（公共，§5 两次法则上提：助手思考子页 + 聊天配置弹窗共用同一份实现）：
 * 滑条按档位刻度离散吸附（steps = 档数 − 2）+ 档位圆点 + 档位名刻度标签，三者共用同一套横向落点。
 *
 * 视觉与几何全部走公共 [HollowSliderTrack]（轨道条 + 环脚印圆缺口 + 档位圆点 + 空心环），
 * 与知识库 topK/阈值、助手背景不透明度等连续滑条**同一套轨道口径**：环心行程 = 轨道槽整宽、
 * 环心距轨道两端恒一个环外半径（最外档环外缘正好贴轨道端、环整颗在轨道内）、缺口 = 环外圆、填充贴环外弧。
 * 滑块槽同样用 2×环宽的隐形占位撑出，M3 的触摸映射与自绘几何同源（拖动不滞后）。
 * 刻度标签仍按「每格 weight(1f)」布点（保住整格点按跳档），格内文字按同一落点做像素级平移对齐环心。
 * 档位不足 2 个时不渲染（无可选择）；零字符串资源，档名全参数传入。
 */
@Composable
fun ThinkingLevelSlider(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (labels.size < 2) return
    // 1.5.0-alpha28：thumb/track 插槽只挂在 SliderState 重载上（value 版无插槽），故走 rememberSliderState
    // 位置传参 = (初始值, steps, valueRange)——该 alpha 版形参名与稳定版不同，具名传参会编译失败
    val sliderState = rememberSliderState(
        selectedIndex.toFloat(),
        labels.size - 2,
        0f..(labels.size - 1).toFloat(),
    )
    // 外部档位变化（点刻度标签 / 写库回流 / 子页与弹窗联动）同步回滑条位置
    LaunchedEffect(selectedIndex) {
        val target = selectedIndex.toFloat()
        if (sliderState.value != target) sliderState.value = target
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Slider(
            state = sliderState,
            // ⚠ M3 1.5 的 state 重载：一旦给了 onValueChange，**内部就不再写 state.value**
            // （Slider.kt `dispatchRawDeltaInternal`：onValueChange != null ⇒ 交给调用方写，自己不动）
            // ⇒ 必须在这里就地写回，否则拖动手势被吃掉、环原地不动（2026-10-26「思考等级无法左右滑动」事故根因）。
            // 写回走 state 的自动吸附（shouldAutoSnap ⇒ 落到最近档位），再按整数档位回调外部。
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

/**
 * 档位名刻度行：每格等宽 weight(1f)（保住整格点按跳档的手感），
 * 格内文字按刻度落点做像素级平移——把「等分格中心」搬到「环心」（首末档同样落在环心上，不再贴边近似）。
 */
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
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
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