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

// —— 骨架几何（私有集中，ui-rules §3.7）——
// 行条高度/圆角按「正文一行文字」的量级取值，占位观感与真实气泡同族
private val skeletonLineHeight = 14.dp
private val skeletonLineSpacing = 7.dp
private val skeletonGroupSpacing = 22.dp
private val skeletonCorner = 7.dp
private val skeletonHorizontalInset = 18.dp
private val skeletonTopInset = 14.dp

/** 助手组一行行条的宽度占比（模拟多行长消息） */
private const val assistantWide = 0.72f
private const val assistantMid = 0.66f
private const val assistantShort = 0.42f

/** 用户短条宽度占比（模拟一句话回话） */
private const val userShort = 0.3f

/**
 * 会话装载骨架（2026-10-16 方案 A，Discord/Lody「shape without text」模式）：无缓存首切到
 * 大会话时，整树读 + 快照提升需要 1~2 秒——此前占位是**空白屏**，内容迟到后一次性砸入
 * LazyColumn（无占位的裸替换 = 突兀感本体，ui-rules §3.9 感知交付定调）。本件 = 该空窗的
 * 「形状占位」：几枚模拟对话节奏的灰底圆角条（无文字、无动效，不透明度稳定不闪），内容到达
 * 后由 [com.mine.minechat.feature.chat.component.ChatSessionSwitcher] 内层 Crossfade 浮现接管。
 *
 * 两环分工照 §3.9：**渐进管首次**（本骨架）、**缓存管回滚**——命中转场快照缓存的会话永不
 * 进骨架（切回 = 用户预期「它就在那里」，秒回终态）。
 */
@Composable
internal fun SessionLoadingSkeleton(
    innerPadding: PaddingValues,
    modifier: Modifier = Modifier,
    /** 悬浮顶栏内衬：静态骨架不滚动，直接让开整条（语义同 MessageListBody 的 contentTopInset）。 */
    contentTopInset: Dp = 0.dp,
) {
    val blockColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f)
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
        SkeletonGroup(blockColor, blockShape, listOf(assistantWide, assistantMid, assistantShort))
        Spacer(Modifier.height(skeletonGroupSpacing))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Box(
                Modifier
                    .fillMaxWidth(userShort)
                    .height(skeletonLineHeight)
                    .background(blockColor, blockShape)
            )
        }
        Spacer(Modifier.height(skeletonGroupSpacing))
        SkeletonGroup(blockColor, blockShape, listOf(0.6f, 0.35f))
    }
}

/** 一组左对齐行条（模拟助手侧一条多行消息） */
@Composable
private fun SkeletonGroup(
    blockColor: Color,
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
                    .background(blockColor, blockShape)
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
