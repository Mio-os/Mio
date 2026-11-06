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
import com.mine.minechat.core.designsystem.theme.textColors

// 生成中指示器尺寸（28dp）
private val SpinnerSize = 28.dp

// 生成中指示器：发送后等待上游首个响应期间显示转圈（不带头像）；flowNode 非空时旁显当前节点名。
@Composable
fun GeneratingIndicator(flowNode: String? = null, modifier: Modifier = Modifier) {
    if (flowNode == null) {
        ContainedLoadingIndicator(
            modifier = modifier.size(SpinnerSize),
            // 去掉容器背景圆，只留扫动弧；弧色跟随主题主色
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
                color = MaterialTheme.textColors.secondary,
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