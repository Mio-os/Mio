package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
// 「双轴居中」由调用方给的定高 modifier（fillMaxSize / weight）达成，同时接入垂直嵌套滚动以支持推收大标题。
@Composable
fun EmptyStateHint(
    text: String,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        if (constraints.hasFixedHeight) {
            val viewportHeight = maxHeight
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(viewportHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    EmptyStateHintText(text)
                }
            }
        } else {
            EmptyStateHintText(text)
        }
    }
}

@Composable
private fun EmptyStateHintText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.textColors.secondary,
        textAlign = TextAlign.Center,
    )
}

@Preview(showBackground = true)
@Composable
private fun EmptyStateHintPreview() {
    MineChatTheme {
        Box(Modifier.fillMaxSize()) {
            EmptyStateHint(
                text = "暂无",
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
