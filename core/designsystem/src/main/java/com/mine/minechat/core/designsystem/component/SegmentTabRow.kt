package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
 * 分段页签条（页签页唯一标准）：**悬浮药丸胶囊**——wrap 居中浮于内容之上
 * （2026-10-07 悬浮化：原 Scaffold bottomBar 槽位型压矮内容区 → 覆盖型退位；
 * 内容从条底下穿过，宿主滚动容器底部避让 `Dimens.fabClearance`——世界书悬浮
 * 「添加条目」按钮同款语义，用户判「条目直接穿过去」）。
 * 容器 surfaceContainerHigh + 投影 3dp（悬浮语言，对齐聊天页工具泡）；
 * **选中段 = surfaceBright 浮起胶囊 + onSurface 文字**（批一 primaryContainer
 * 品牌蓝实心太重、整条通栏太大——用户反馈三连，同日收敛：高度 40→32、
 * 通栏 fillMaxWidth→wrap 居中、圆角升药丸级）。
 * 尺寸统一取 `Dimens.segmentTab*`。
 * 分段不用 M3 Button——固定水平内衬的紧凑段（历史：M3 默认 24dp 内容内衬让
 * 4 页签窄屏塌成省略号，2026-09-17 修复）。
 */
@Composable
fun SegmentTabRow(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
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
                modifier = Modifier.height(Dimens.segmentTabHeight),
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
