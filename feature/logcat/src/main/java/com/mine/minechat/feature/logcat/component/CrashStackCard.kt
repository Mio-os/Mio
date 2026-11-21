package com.mine.minechat.feature.logcat.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.logcat.R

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
        val stackShape = RoundedCornerShape(StackCardCorner)
        Surface(
            shape = stackShape,
            color = Color.Transparent,
            modifier = Modifier.surface(solidStyle(SchemeColorSlot.SurfaceBright), stackShape),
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
    MineChatTheme {
        CrashStackCard(
            stack = "java.lang.IllegalStateException: 示例崩溃\n" +
                "\tat com.mine.minechat.feature.chat.ChatViewModel.send(ChatViewModel.kt:42)",
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
