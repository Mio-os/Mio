package com.mine.mio.feature.logcat.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.logcat.LogcatPhase
import com.mine.mio.feature.logcat.LogcatUiState
import com.mine.mio.feature.logcat.R
import com.mine.mio.core.designsystem.theme.mioSpacing

// 终端列表私有尺寸
private val LineVerticalPadding = 1.dp
private val ListSideInset = 12.dp

// logcat -v time 行首格式：时间 PID TID 级别 标签
private val LogLevelPattern = Regex("""^\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d{3}\s+\d+\s+\d+\s+([VDIWEF])\s""")

// 终端式日志列表：顶部溢出提示（更早的行已被丢弃）+ 等宽着色行
@Composable
internal fun LogcatLineList(uiState: LogcatUiState, listState: LazyListState) {
    val topInset = LocalSettingsTabsTopInset.current
    val listTopInset = MaterialTheme.mioSpacing.xs
    val listBottomInset = MaterialTheme.mioSpacing.s
    val hasOverflow = uiState.lineCount > uiState.lines.size
    Column(modifier = Modifier.fillMaxSize()) {
        if (hasOverflow) {
            Text(
                text = stringResource(R.string.logcat_overflow, uiState.lineCount, uiState.lines.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.secondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = ListSideInset, end = ListSideInset, top = topInset + listTopInset, bottom = listTopInset),
            )
        }
        val baseLineNumber = (uiState.lineCount - uiState.lines.size).coerceAtLeast(0L)
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = ListSideInset,
                end = ListSideInset,
                top = if (hasOverflow) 0.dp else topInset,
                bottom = listBottomInset,
            ),
        ) {
            itemsIndexed(
                items = uiState.lines,
                key = { index, _ -> baseLineNumber + index },
                contentType = { _, _ -> "log-line" },
            ) { _, line -> LogcatLine(line = line) }
        }
    }
}

// 单行日志：等宽小字，按级别着色
@Composable
private fun LogcatLine(line: String) {
    val level = remember(line) { LogLevelPattern.find(line)?.groupValues?.get(1) }
    Text(
        text = line,
        style = MaterialTheme.typography.bodySmall,
        fontFamily = MaterialTheme.mioCodeFontFamily,
        color = when (level) {
            "W" -> MaterialTheme.extendColors.orange6
            "E", "F" -> MaterialTheme.textColors.danger
            "I" -> MaterialTheme.textColors.primary
            else -> MaterialTheme.textColors.secondary
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = LineVerticalPadding),
    )
}

// 空态提示：按阶段给出引导文案，复用公共 EmptyStateHint
@Composable
internal fun LogcatEmptyHint(phase: LogcatPhase, modifier: Modifier = Modifier) {
    val hint = when (phase) {
        LogcatPhase.Idle -> stringResource(R.string.logcat_hint_idle)
        LogcatPhase.Recording -> stringResource(R.string.logcat_hint_recording)
        LogcatPhase.Stopped -> stringResource(R.string.logcat_hint_empty)
    }
    EmptyStateHint(text = hint, modifier = modifier)
}

@Preview(showBackground = true)
@Composable
private fun LogcatLineListPreview() {
    MioTheme {
        LogcatLineList(
            uiState = LogcatUiState(
                phase = LogcatPhase.Recording,
                lines = listOf(
                    "09-09 21:03:44.101 12345 12345 I Mio: 应用启动完成",
                    "09-09 21:03:44.233 12345 12390 D OkHttp: --> POST https://api.deepseek.com/chat/completions",
                    "09-09 21:03:45.871 12345 12390 W System.err: 响应缓慢 1638ms",
                    "09-09 21:03:46.002 12345 12390 E OkHttp: socket timeout",
                ),
                lineCount = 3400,
            ),
            listState = LazyListState(),
        )
    }
}
