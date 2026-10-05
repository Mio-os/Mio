package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlin.math.roundToInt

/**
 * 思考档位滑条（公共，§5 两次法则上提：助手思考子页 + 聊天配置弹窗共用同一份实现）：
 * 滑条按档位刻度离散吸附（steps = 档数 − 2）+ 档位名刻度标签。
 * 标签首/末贴边、中间居中（与滑条两端点对齐）；点标签可直接跳档；空白档名显「—」。
 * 档位不足 2 个时不渲染滑条（无可选择）。零字符串资源：档名全部由调用方传入。
 * 滑块走公共换皮 [HollowThumbSlider]（空心环，全项目滑条同款），轨道默认样式、已铲 Expressive 断口。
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
        HollowThumbSlider(
            state = sliderState,
            onValueChange = { onSelect(it.roundToInt()) },
            modifier = Modifier.fillMaxWidth(),
        )
        ThinkingTickLabels(labels = labels, selectedIndex = selectedIndex, onSelect = onSelect)
    }
}

/** 滑条下方的档位名刻度行：每格等宽 weight(1f)，首格左对齐 / 末格右对齐 / 中间居中。 */
@Composable
private fun ThinkingTickLabels(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth()) {
        labels.forEachIndexed { i, raw ->
            val label = raw.trim().ifEmpty { "—" }
            val active = i == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(i) }
                    .padding(top = Dimens.spacingXs),
                contentAlignment = when (i) {
                    0 -> Alignment.CenterStart
                    labels.lastIndex -> Alignment.CenterEnd
                    else -> Alignment.Center
                },
            ) {
                Text(
                    text = label,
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
            ThinkingLevelSlider(
                labels = listOf("关闭", "低", "中", "高"),
                selectedIndex = 1,
                onSelect = {},
            )
            ThinkingLevelSlider(labels = listOf("关闭"), selectedIndex = 0, onSelect = {})
        }
    }
}
