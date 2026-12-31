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
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.mioSpacing

// 工具页「标题 + 可编辑长文本」卡（本地工具详情 / MCP 工具清单共用）。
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
                .padding(MaterialTheme.mioSpacing.l),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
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
                modifier = Modifier.padding(top = MaterialTheme.mioSpacing.xs),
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
            modifier = Modifier.padding(MaterialTheme.mioSpacing.l),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
        ) {
            ToolDescriptionCard(
                title = "web_fetch",
                value = "抓取并解析指定网页正文，返回清理后的可读文本",
                onValueChange = {},
                label = "描述",
            )
        }
    }
}
