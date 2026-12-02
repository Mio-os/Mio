package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors

// 定高双轴居中并接入垂直嵌套滚动的容器：用于页签/无滚动骨架下的空态、加载态与异常重试态，确保可推收大标题。
@Composable
fun CenteredScrollableBox(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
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
                    content = content,
                )
            }
        } else {
            content()
        }
    }
}

// 列表空态占位唯一标准：灰字提示，盒内双轴居中；
// scrollable=true 时走 CenteredScrollableBox（定高页接入垂直嵌套滚动以推收大标题）；
// 弹窗/菜单内等已有滚动或固有尺寸测量上下文传 scrollable=false，避开 BoxWithConstraints（SubcomposeLayout）。
@Composable
fun EmptyStateHint(
    text: String,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
) {
    if (scrollable) {
        CenteredScrollableBox(modifier = modifier) {
            EmptyStateHintText(text)
        }
    } else {
        Box(
            modifier = modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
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
    MioTheme {
        Box(Modifier.fillMaxSize()) {
            EmptyStateHint(
                text = "暂无",
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
