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

/**
 * 列表空态占位唯一标准（2026-10-02 统一预设/世界书/正则/MCP/知识库等散写占位）：
 * 灰字提示（bodyMedium / onSurfaceVariant），盒内水平+垂直双轴居中、文字自身也居中。
 *
 * 摆放约定——「双轴居中」由调用方给的 [modifier] 撑满剩余空间达成：
 * - 非滚动容器（[SettingsPage] 传 `contentScrollable = false` 的空态分支 / 普通 Box）→ `Modifier.fillMaxSize()`；
 * - LazyColumn 空态 item → `Modifier.fillParentMaxSize()`（item 作用域专属，撑满视口而非行高）。
 * 组件自身只兜底 fillMaxWidth（水平居中始终成立），不自带 fillMaxSize——
 * 塞进滚动容器时无限高约束下 fillMaxHeight 无效，反而误导调用方以为已垂直居中。
 */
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
            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
