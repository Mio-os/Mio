package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 生成中指示器尺寸（对齐 MR ChatList 的 ContainedLoadingIndicator 28dp）
private val SpinnerSize = 28.dp

/**
 * 生成中指示器（对齐 MR）：只显示一个谷歌多边形转圈，不显示头像。
 * 对应「点发送 → 等待上游首个响应」期间的加载态；响应到来、消息真正有内容后才渲染头像。
 * #65 M2：[flowNode] 非空（流程 Run 在飞）时转圈旁显示当前节点名——同排文本不改容器高度（守 §3.9）。
 */
@Composable
fun GeneratingIndicator(flowNode: String? = null, modifier: Modifier = Modifier) {
    if (flowNode == null) {
        ContainedLoadingIndicator(
            modifier = modifier.size(SpinnerSize),
            // 去掉容器（背景圆），只留扫动弧；弧色跟随主题主色 primary（侧边栏分区头 / 分组标题 / 设置图标同款，跟随明暗）
            containerColor = Color.Transparent,
            indicatorColor = MaterialTheme.colorScheme.primary,
        )
    } else {
        Row(
            modifier = modifier.height(SpinnerSize),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ContainedLoadingIndicator(
                modifier = Modifier.size(SpinnerSize),
                containerColor = Color.Transparent,
                indicatorColor = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = flowNode,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun GeneratingIndicatorPreview() {
    MineChatTheme {
        GeneratingIndicator(flowNode = "抽取要点")
    }
}