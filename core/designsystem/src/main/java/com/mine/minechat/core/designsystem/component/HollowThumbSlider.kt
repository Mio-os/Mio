package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 空心环滑块私有尺寸（集中声明，design/claude/ui-rules.md §3.7）
private val HollowThumbSize = 18.dp
private val HollowThumbBorderWidth = 3.dp
private val HollowThumbCoreSize = 9.dp

// 铲掉 M3 Expressive 轨道默认断口：1.5.0-alpha28 的 SliderDefaults.Track 默认
// thumbTrackGapSize = 6dp（轨道在滑块两侧断开留缝），显式传 0 恢复轨道连续贯穿滑块
private val ThumbTrackGapSize = 0.dp

/**
 * 空心环滑块滑条（§5 两次法则上提公共换皮：思考档位滑条 + 知识库 topK/阈值 + 助手背景不透明度共用）：
 * M3 Slider 只换滑块——18dp 圆环（primary 色 3dp 描边）+ 居中 9dp primary 实心点，环点之间镂空透出轨道；
 * 轨道保持默认样式，但显式 thumbTrackGapSize=0 铲掉 Expressive 默认的滑块两侧 6dp 断口（轨道连续贯穿）。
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
        thumb = { HollowRingThumb() },
        // 全参 Track 重载（首参位置传，避开 alpha 版形参名风险）；其余参数吃默认 = 除断口外与原样式一致
        track = { trackState ->
            SliderDefaults.Track(trackState, thumbTrackGapSize = ThumbTrackGapSize)
        },
    )
}

/** 空心环滑块：18dp 圆环（primary 色 3dp 描边）+ 居中 9dp primary 实心点，环点之间镂空透出轨道。 */
@Composable
private fun HollowRingThumb() {
    Box(
        modifier = Modifier
            .size(HollowThumbSize)
            .border(HollowThumbBorderWidth, MaterialTheme.colorScheme.primary, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(HollowThumbCoreSize)
                .background(MaterialTheme.colorScheme.primary, CircleShape),
        )
    }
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
