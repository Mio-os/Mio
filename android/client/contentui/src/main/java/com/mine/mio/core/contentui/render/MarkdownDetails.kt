package com.mine.mio.core.contentui.render

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioSpring
import com.mine.mio.core.designsystem.theme.style.resolveBubbleTextSelectionColors
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.contentui.R
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.InlineStyleSpec
import com.mine.mio.core.contentui.render.respectMessageSurface
import com.mine.mio.core.designsystem.theme.styleColors
import dev.chrisbanes.haze.HazeState
import com.mine.mio.core.designsystem.theme.mioSpacing

// details 折叠卡私有尺寸（集中声明，design/claude/ui-rules.md §3.7）；圆角直接用 MaterialTheme.shapes.large（同代码块）
private val DetailsCardVerticalMargin = 4.dp
private val DetailsHeaderPadding = 10.dp
private val DetailsBodyInset = 12.dp
private val DetailsIconSize = 16.dp
private val DetailsIconEndGap = 8.dp

// 原生 HTML <details>+<summary> → Compose 折叠卡：直接消费 DocumentBlock.Details。
@Composable
internal fun MarkdownDetailsBlock(
    block: DocumentBlock.Details,
    hazeState: HazeState? = null,
) {
    var expanded by LocalContentInteraction.current.expansion(block.openByDefault)
    val onExpand = LocalContentInteraction.current.onExpand()
    val contour = MaterialTheme.shapes.large
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.Details, hazeState).respectMessageSurface()
    val neutralSelectionColors = resolveBubbleTextSelectionColors(MaterialTheme.styleColors.colorScheme, usesPrimaryFill = false)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = DetailsCardVerticalMargin)
            .surface(style, contour, hazeState)
            .clip(contour),
    ) {
        // 详情折叠卡自带中性 Details 表面：嵌套在强调色用户气泡内时重置内容高亮与选区回默认色板。
        CompositionLocalProvider(
            LocalContentColor provides MaterialTheme.styleColors.colorScheme.onSurface,
            LocalMarkdownContentColors provides null,
            LocalTextSelectionColors provides neutralSelectionColors,
        ) {
            // 流式增长期间不重复重启 animateContentSize 弹簧（避免与内部表格异步测量错拍抖动），静态点按展开/收起保持缓动。
            val bodyAnim = if (LocalBodyStreaming.current) {
                Modifier
            } else {
                Modifier.animateContentSize(animationSpec = mioSpring())
            }
            Column(modifier = bodyAnim) {
                DetailsHeaderRow(
                    summary = block.summary,
                    contour = contour,
                    expanded = expanded,
                    onToggle = {
                        if (!expanded) onExpand()
                        expanded = !expanded
                    },
                )
                if (expanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = DetailsBodyInset, end = DetailsBodyInset, bottom = DetailsHeaderPadding),
                        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
                    ) {
                        ForEachKeyedBlock(block.children) { child ->
                            MarkdownDocumentBlock(child, hazeState, htmlEnabled = true)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailsHeaderRow(
    summary: List<InlineNode>,
    contour: Shape,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(contour)
            .clickable(onClick = onToggle)
            .padding(DetailsHeaderPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
            contentDescription = null,
            modifier = Modifier
                .size(DetailsIconSize)
                .rotate(if (expanded) 90f else 0f),
            tint = MaterialTheme.styleColors.colorScheme.primary,
        )
        val headerModifier = Modifier
            .weight(1f)
            .padding(start = DetailsIconEndGap)
        if (summary.isNotEmpty()) {
            InlineParagraphBlock(summary, headerModifier, htmlEnabled = true)
        } else {
            Text(
                text = stringResource(R.string.chat_html_details_default),
                style = LocalTextStyle.current.copy(fontWeight = FontWeight.Medium),
                modifier = headerModifier,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun MarkdownDetailsBlockPreview() {
    MaterialTheme {
        MarkdownDetailsBlock(
            block = DocumentBlock.Details(
                blockId = "preview-details",
                summary = listOf(InlineNode.Strong(listOf(InlineNode.Text("角色设定"))), InlineNode.Text("（点击收起）")),
                children = listOf(
                    DocumentBlock.Paragraph(
                        blockId = "preview-p",
                        inlines = listOf(
                            InlineNode.Text("折叠体内的正文，支持 "),
                            InlineNode.StyledSpan(InlineStyleSpec(colorArgb = 0xFFFF0000L), listOf(InlineNode.Text("HTML 白名单"))),
                            InlineNode.Text(" 与嵌套块。"),
                        ),
                    ),
                ),
                openByDefault = true,
            ),
        )
    }
}
