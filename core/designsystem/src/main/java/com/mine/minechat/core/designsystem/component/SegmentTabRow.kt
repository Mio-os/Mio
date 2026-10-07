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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 分段页签条（页签页唯一标准）：胶囊容器 + 等宽分段。
 * **选中段 = primaryContainer 实心胶囊包裹**（onPrimaryContainer 文字）；未选中透明 +
 * onSurfaceVariant 文字。2026-10-07 批一随底部化升级——原选中段与容器同色
 * （surfaceContainerHigh on surfaceContainerHigh）仅剩文字深浅之差、不可辨。
 * 尺寸统一取 `Dimens.segmentTab*`。
 *
 * 分段不用 M3 Button——其默认左右 24dp 内容内衬让 4 页签在窄屏下文字位只剩 ~27dp，
 * 两个汉字塞不下、整条塌成省略号「…」（预设详情页，2026-09-17 修复）；
 * 改 Surface(onClick) + 紧凑内衬（40dp 高 / labelLarge / 同波纹）。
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
            .fillMaxWidth()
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
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    Color.Transparent
                },
                contentColor = if (active) {
                    MaterialTheme.colorScheme.onPrimaryContainer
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
                        style = MaterialTheme.typography.labelLarge,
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
