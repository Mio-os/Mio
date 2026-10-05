package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.layout.size
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 生成中指示器尺寸（对齐 MR ChatList 的 ContainedLoadingIndicator 28dp）
private val SpinnerSize = 28.dp

/**
 * 生成中指示器（对齐 MR）：只显示一个谷歌多边形转圈，不显示头像。
 * 对应「点发送 → 等待上游首个响应」期间的加载态；响应到来、消息真正有内容后才渲染头像。
 */
@Composable
fun GeneratingIndicator(modifier: Modifier = Modifier) {
    ContainedLoadingIndicator(
        modifier = modifier.size(SpinnerSize),
        // 去掉容器（背景圆），只留扫动弧；弧色跟随主题主色 primary（侧边栏分区头 / 分组标题 / 设置图标同款，跟随明暗）
        containerColor = Color.Transparent,
        indicatorColor = MaterialTheme.colorScheme.primary,
    )
}

@Preview(showBackground = true)
@Composable
private fun GeneratingIndicatorPreview() {
    MineChatTheme {
        GeneratingIndicator()
    }
}