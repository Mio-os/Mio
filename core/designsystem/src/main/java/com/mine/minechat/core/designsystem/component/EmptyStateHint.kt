package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors

// 列表空态占位唯一标准：灰字提示，盒内双轴居中；
// 「双轴居中」由调用方给的 modifier 撑满剩余空间达成（组件自身只兜底 fillMaxWidth）
@Composable
fun EmptyStateHint(
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.textColors.secondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun EmptyStateHintPreview() {
    MineChatTheme {
        Box(Modifier.fillMaxSize()) {
            EmptyStateHint(
                text = "暂无预设，点击右上角 + 新建或导入",
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
