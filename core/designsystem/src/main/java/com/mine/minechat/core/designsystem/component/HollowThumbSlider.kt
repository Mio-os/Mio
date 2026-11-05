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

// 空心环滑块滑条（连续滑条唯一标准）：M3 Slider 只留拖动/吸附/无障碍语义，视觉全交 HollowSliderTrack 自绘；
// 滑块槽用 2×环宽隐形占位撑出（环心行程 = 槽整宽），调用方只传 state
@Composable
fun HollowThumbSlider(
    state: SliderState,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    Slider(
        state = state,
        // state 重载下传了 onValueChange 内部就不再写 state.value，组件这层负责写回（环跟着手指走）
        onValueChange = { raw ->
            state.value = raw
            onValueChange(raw)
        },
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