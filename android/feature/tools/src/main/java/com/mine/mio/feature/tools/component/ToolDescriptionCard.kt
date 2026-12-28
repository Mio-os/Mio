package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors

// 工具页「标题 + 可编辑长文本」卡（本地工具详情 / MCP 工具清单 / Hanime1 Cookie 三处共用）。
// 硬约束：多行可编辑框不许放进 CardGroup.item(supportingContent)（非自由容器，框内拖不动），一律用本件。
@Composable
internal fun ToolDescriptionCard(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    minLines: Int = 3,
    maxLines: Int = 6,
) {
    val shapes = LocalMioStyleKit.current.shapes
    val shape = shapes.shapeFor(shapes.groupOuterCorner)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            if (hint != null) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                )
            }
            EditorTextField(
                label = label,
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.padding(top = Dimens.spacingXs),
                minLines = minLines,
                maxLines = maxLines,
                labelStyle = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ToolDescriptionCardPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            ToolDescriptionCard(
                title = "moegirl_search",
                value = "搜索ACG、二次元、动漫、游戏相关条目 — 萌娘百科专用搜索",
                onValueChange = {},
                label = "描述",
            )
        }
    }
}
