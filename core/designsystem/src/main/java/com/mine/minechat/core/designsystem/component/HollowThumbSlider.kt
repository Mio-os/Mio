package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 空心环滑块滑条（连续滑条唯一标准：知识库 topK/阈值 + 助手背景不透明度共用）：
 * M3 Slider 只保留拖动 / 吸附 / 无障碍语义，视觉全部交给 [HollowSliderTrack] 自绘
 * （轨道条 + 环脚印圆缺口 + 空心环，缺口 = 环外圆、填充贴环外弧，全项目滑条同一套几何）。
 * 滑块槽用 2×环宽的**隐形占位**撑出：M3 靠滑块宽算轨道槽与触摸映射，占位撑出的槽宽
 * 恰好让环心行程 = 槽整宽（自绘环因此与手指一一对应，且轨道视觉宽度 = 滑条宽 − 环外径）。
 * 1.5.0-alpha28 的 thumb/track 插槽只挂在 SliderState 重载上（且必须成对传），本组件统一封装插槽，
 * 调用方只管传 rememberSliderState 的 state，无需关心 alpha 版插槽细节。
 */
@Composable
fun HollowThumbSlider(
    state: SliderState,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    Slider(
        state = state,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        modifier = modifier,
        thumb = { Spacer(modifier = Modifier.size(HollowThumbSize * 2)) },
        track = { trackState -> HollowSliderTrack(state = trackState) },
    )
}

@Preview(showBackground = true)
@Composable
private fun HollowThumbSliderPreview() {
    MineChatTheme {
        // 位置传参 = (初始值, steps, 范围)——alpha28 形参名与稳定版不同，具名传参会编译失败
        val state = rememberSliderState(0.4f, 0, 0f..1f)
        HollowThumbSlider(
            state = state,
            onValueChange = {},
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL),
        )
    }
}