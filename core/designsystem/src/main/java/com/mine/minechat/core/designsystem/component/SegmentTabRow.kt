package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalMinimumInteractiveComponentEnforcement
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 分段页签条（页签页唯一标准）：**动态撑开的悬浮药丸**——父给的宽度上限内
 * `fillMaxWidth` 撑满（左右屏幕边距由宿主给，2026-10-07 用户令「别写死、动态撑开」；
 * 初版纯 wrap 随文字=「小虫」被否），分段 `weight(1f)` 等分宽度。
 * 悬浮语言：浮于内容之上（世界书悬浮「添加条目」同款语义），容器 surfaceContainerHigh +
 * 投影 3dp；**选中段 = surfaceBright 浮起胶囊 + onSurface 文字**（primaryContainer
 * 品牌蓝「太重」收敛）；段高 36 / 容器 44dp（iOS HIG 触控甜区；40 通栏「太大」→ 32
 * 「过瘦」→ 44 定案）+ 关闭 M3 最小触达强制（48dp 布局虚胖）同日修正。
 * 尺寸统一取 `Dimens.segmentTab*`。
 * 分段不用 M3 Button——默认 24dp 内容内衬让 4 页签窄屏塌省略号（2026-09-17 修复）。
 */
@Composable
fun SegmentTabRow(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 关闭 M3 最小触达强制（48dp）：32dp 分段不再被撑到 48dp 布局高（药丸容器视觉 40dp）
    CompositionLocalProvider(LocalMinimumInteractiveComponentEnforcement provides false) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .shadow(
                    elevation = Dimens.segmentTabElevation,
                    shape = RoundedCornerShape(Dimens.segmentTabCorner),
                )
                .clip(RoundedCornerShape(Dimens.segmentTabCorner))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(Dimens.segmentTabInnerPadding),
            horizontalArrangement = Arrangement.spacedBy(Dimens.segmentTabGap),
        ) {
            tabs.forEachIndexed { index, title ->
                val active = selected == index
                Surface(
                    onClick = { onSelect(index) },
                    modifier = Modifier
                        .weight(1f)
                        .height(Dimens.segmentTabHeight),
                    shape = RoundedCornerShape(Dimens.segmentTabButtonCorner),
                    color = if (active) {
                        MaterialTheme.colorScheme.surfaceBright
                    } else {
                        Color.Transparent
                    },
                    contentColor = if (active) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                ) {
                    Box(
                        // 段宽由 weight 等分（约束有界），fillMaxSize 安全：文字水平居中
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = Dimens.segmentTabTextPaddingH),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SegmentTabRowPreview() {
    MineChatTheme {
        Column(modifier = Modifier.padding(Dimens.spacingL)) {
            var selected by remember { mutableIntStateOf(0) }
            SegmentTabRow(
                tabs = listOf("内容", "关键字", "激活"),
                selected = selected,
                onSelect = { selected = it },
            )
        }
    }
}
