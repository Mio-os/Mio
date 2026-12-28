package com.mine.mio.feature.logcat.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.style.surface
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.logcat.R
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot

// 堆栈卡私有尺寸：内滚前限高 + 圆角对齐分组气泡
private val StackCardMaxHeight = 300.dp
private val StackCardCorner = 14.dp

// 最新崩溃堆栈卡：等宽字体气泡，可选中复制，超高内部滚动
@Composable
internal fun CrashStackCard(stack: String?, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = stringResource(R.string.crash_latest_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.textColors.link,
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = Dimens.cardGroupTitleStart,
                    top = Dimens.cardGroupTitleVertical,
                    bottom = Dimens.cardGroupTitleVertical,
                ),
        )
        // 填充归 surface 收口（surfaceBright 纯色槽）
        val stackShape = MaterialTheme.mioShapes.shapeFor(StackCardCorner)
        Surface(
            shape = stackShape,
            color = Color.Transparent,
            modifier = Modifier.surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), stackShape),
        ) {
            SelectionContainer {
                Text(
                    text = stack?.takeIf { it.isNotBlank() } ?: stringResource(R.string.crash_stack_empty),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .padding(Dimens.spacingM)
                        .heightIn(max = StackCardMaxHeight)
                        .verticalScroll(rememberScrollState()),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun CrashStackCardPreview() {
    MioTheme {
        CrashStackCard(
            stack = "java.lang.IllegalStateException: 示例崩溃\n" +
                "\tat com.mine.mio.feature.chat.ChatViewModel.send(ChatViewModel.kt:42)",
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
