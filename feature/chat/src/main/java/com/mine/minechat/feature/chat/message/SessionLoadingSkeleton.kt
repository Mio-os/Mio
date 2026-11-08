package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.SurfaceStyle
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface

// 骨架几何（私有集中）：行条高度/圆角按「正文一行文字」的量级取值
private val skeletonLineHeight = 14.dp
private val skeletonLineSpacing = 7.dp
private val skeletonGroupSpacing = 22.dp
private val skeletonCorner = 7.dp
private val skeletonHorizontalInset = 18.dp
private val skeletonTopInset = 14.dp

// 助手组一行行条的宽度占比（模拟多行长消息）
private const val assistantWide = 0.72f
private const val assistantMid = 0.66f
private const val assistantShort = 0.42f

// 用户短条宽度占比（模拟一句话回话）
private const val userShort = 0.3f

// 会话装载骨架：无缓存首切大会话（整树读 1~2 秒）时的形状占位——灰底圆角条模拟对话节奏，
// 内容到达后由 ChatSessionSwitcher 内层 Crossfade 浮现接管；命中转场快照缓存的会话不进骨架
@Composable
internal fun SessionLoadingSkeleton(
    innerPadding: PaddingValues,
    modifier: Modifier = Modifier,
    // 悬浮顶栏内衬：静态骨架不滚动，直接让开整条
    contentTopInset: Dp = 0.dp,
) {
    // 填充归 surface 收口（surfaceContainerHigh@0.65 骨架块）
    val blockStyle = solidStyle(SchemeColorSlot.SurfaceContainerHigh, 0.65f)
    val blockShape = RoundedCornerShape(skeletonCorner)
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(innerPadding)
            .padding(
                start = skeletonHorizontalInset,
                end = skeletonHorizontalInset,
                top = skeletonTopInset + contentTopInset,
            ),
    ) {
        // 对话节奏：助手长块（三行）→ 用户一句（右对齐短条）→ 助手收尾块（两行）
        SkeletonGroup(blockStyle, blockShape, listOf(assistantWide, assistantMid, assistantShort))
        Spacer(Modifier.height(skeletonGroupSpacing))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Box(
                Modifier
                    .fillMaxWidth(userShort)
                    .height(skeletonLineHeight)
                    .surface(blockStyle, blockShape)
            )
        }
        Spacer(Modifier.height(skeletonGroupSpacing))
        SkeletonGroup(blockStyle, blockShape, listOf(0.6f, 0.35f))
    }
}

// 一组左对齐行条（模拟助手侧一条多行消息）
@Composable
private fun SkeletonGroup(
    blockStyle: SurfaceStyle,
    blockShape: RoundedCornerShape,
    widths: List<Float>,
) {
    Column {
        widths.forEachIndexed { index, fraction ->
            if (index > 0) Spacer(Modifier.height(skeletonLineSpacing))
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(skeletonLineHeight)
                    .surface(blockStyle, blockShape)
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SessionLoadingSkeletonPreview() {
    MineChatTheme {
        SessionLoadingSkeleton(innerPadding = PaddingValues())
    }
}
