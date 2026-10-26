package com.mine.minechat.feature.logcat.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.logcat.LogcatPhase
import com.mine.minechat.feature.logcat.LogcatUiState
import com.mine.minechat.feature.logcat.R

// ── 终端列表私有尺寸/颜色 ──
private val LineVerticalPadding = 1.dp
private val ListSideInset = 12.dp
private val ListTopInset = Dimens.spacingXs
private val ListBottomInset = Dimens.spacingS
// W 级日志警示黄（对齐 Android Studio Logcat 配色）
private val WarningLevelColor = Color(0xFFF9AB00)

// logcat -v time 行首：MM-DD HH:MM:SS.mmm PID TID 级别 标签: 正文
private val LogLevelPattern = Regex("""^\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d{3}\s+\d+\s+\d+\s+([VDIWEF])\s""")

/** 终端式日志列表：顶部溢出提示（累计记录行数 > 当前保留行数，即更早的行已被丢弃）+ 等宽着色行。 */
@Composable
internal fun LogcatLineList(uiState: LogcatUiState, listState: LazyListState) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (uiState.lineCount > uiState.lines.size) {
            Text(
                text = stringResource(R.string.logcat_overflow, uiState.lineCount, uiState.lines.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ListSideInset, vertical = ListTopInset),
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ListSideInset, end = ListSideInset, bottom = ListBottomInset),
        ) {
            items(uiState.lines) { line -> LogcatLine(line = line) }
        }
    }
}

/** 单行日志：等宽小字，按级别着色 V/D（次级）I（正文）W（黄）E/F（错误）。 */
@Composable
private fun LogcatLine(line: String) {
    val level = remember(line) { LogLevelPattern.find(line)?.groupValues?.get(1) }
    Text(
        text = line,
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
        color = when (level) {
            "W" -> WarningLevelColor
            "E", "F" -> MaterialTheme.colorScheme.error
            "I" -> MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = LineVerticalPadding),
    )
}

/** 空态提示：Idle 引导点「开始」；录制中等待首行；停止后无日志。 */
@Composable
internal fun LogcatEmptyHint(phase: LogcatPhase, modifier: Modifier = Modifier) {
    val hint = when (phase) {
        LogcatPhase.Idle -> stringResource(R.string.logcat_hint_idle)
        LogcatPhase.Recording -> stringResource(R.string.logcat_hint_recording)
        LogcatPhase.Stopped -> stringResource(R.string.logcat_hint_empty)
    }
    Text(
        text = hint,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.outline,
        // 长句换行时每行也居中（双轴居中由宿主 Box 提供，这里只管文字自身排版）
        textAlign = TextAlign.Center,
        modifier = modifier,
    )
}

@Preview(showBackground = true)
@Composable
private fun LogcatLineListPreview() {
    MineChatTheme {
        LogcatLineList(
            uiState = LogcatUiState(
                phase = LogcatPhase.Recording,
                lines = listOf(
                    "09-09 21:03:44.101 12345 12345 I MineChat: 应用启动完成",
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
