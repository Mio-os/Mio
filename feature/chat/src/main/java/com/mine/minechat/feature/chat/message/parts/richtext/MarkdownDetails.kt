package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.feature.chat.R
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.feature.chat.message.LocalListAnchor
import com.mine.minechat.feature.chat.message.LocalReadOrdinal
import com.mine.minechat.feature.chat.message.LocalSelectingMessageBody
import com.mine.minechat.feature.chat.message.restoredExpansion
import com.mine.minechat.feature.chat.message.rememberReadExpansion
import com.mine.minechat.feature.chat.message.rememberReadingToken
import com.mine.minechat.feature.chat.message.parts.respectMessageSurface
import dev.chrisbanes.haze.HazeState
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node

// details 折叠卡私有尺寸（集中声明，design/claude/ui-rules.md §3.7）；圆角直接用 MaterialTheme.shapes.large（同代码块）
private val DetailsCardVerticalMargin = 4.dp
private val DetailsHeaderPadding = 10.dp
private val DetailsBodyInset = 12.dp
private val DetailsIconSize = 16.dp
private val DetailsIconEndGap = 8.dp

// <details> 拆解结果：首个 summary = 标题行，其余子节点 = 折叠体；open 属性 = 默认展开。
internal data class DetailsParts(
    val summary: Element?,
    val body: List<Node>,
    val openByDefault: Boolean,
)

// 提取 details 的标题/折叠体/默认展开态；第二个及以后的 summary 归入折叠体。
internal fun Element.detailsParts(): DetailsParts {
    val summary = children().firstOrNull { it.tagName().lowercase() == "summary" }
    return DetailsParts(
        summary = summary,
        body = childNodes().filter { it !== summary },
        openByDefault = hasAttr("open"),
    )
}

// 原生 HTML <details>+<summary> → Compose 折叠卡：标题行点击展开/收起，折叠体逐子节点递归 MarkdownBlock。
// 外观走表面风格槽 details；仅 htmlEnabled 时进入本组件。
@Composable
internal fun MarkdownDetailsBlock(
    element: Element,
    formulas: List<String>,
    hazeState: HazeState? = null,
) {
    val parts = element.detailsParts()
    if (LocalSelectingMessageBody.current) {
        Column(verticalArrangement = Arrangement.spacedBy(MarkdownBlockGap)) {
            parts.summary?.let { Paragraph(it.childNodes(), formulas, htmlEnabled = true) }
            parts.body.forEach { MarkdownBlock(it, formulas, hazeState, htmlEnabled = true) }
        }
        return
    }
    val ordinal = LocalReadOrdinal.current
    val initial = ordinal?.let { restoredExpansion(it) } ?: parts.openByDefault
    var expanded by rememberSaveable { mutableStateOf(initial) }
    if (ordinal != null) rememberReadExpansion(ordinal, expanded)
    // 只有用户点过才算读位（openByDefault=true 是内容默认态，不是用户意图）
    var userToggled by remember { mutableStateOf(false) }
    val listAnchor = LocalListAnchor.current
    rememberReadingToken(active = expanded && userToggled, listAnchor = listAnchor)
    val contour = MaterialTheme.shapes.large
    // 经「显示消息气泡」门：关 = 颗粒态完全隐身 / 玻璃态无色玻璃（与气泡同一条契约）
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.Details, hazeState).respectMessageSurface()
    Surface(
        shape = contour,
        // 填充/描边全由 Modifier.surface 收口，Surface 只做壳
        color = Color.Transparent,
        // 显式 contentColor：透明壳时 contentColorFor 推导不出 onSurface，正文会变黑（同 ThinkingBlock）
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = DetailsCardVerticalMargin)
            .surface(style, contour, hazeState),
    ) {
        Column(modifier = Modifier.animateContentSize()) {
            DetailsHeaderRow(
                summary = parts.summary,
                formulas = formulas,
                contour = contour,
                expanded = expanded,
                onToggle = {
                    userToggled = true
                    expanded = !expanded
                },
            )
            if (expanded) {
                // 块距走样式（#40，子块默认 12dp）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = DetailsBodyInset, end = DetailsBodyInset, bottom = DetailsHeaderPadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    parts.body.forEach { MarkdownBlock(it, formulas, hazeState, htmlEnabled = true) }
                }
            }
        }
    }
}

// 标题行：旋转箭头 + summary 行内渲染（无 summary 回退默认文案），整行点击展开/收起。
@Composable
private fun DetailsHeaderRow(
    summary: Element?,
    formulas: List<String>,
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
            imageVector = AppIcons.Chevron_Right,
            contentDescription = null,
            modifier = Modifier
                .size(DetailsIconSize)
                .rotate(if (expanded) 90f else 0f),
            tint = MaterialTheme.colorScheme.primary,
        )
        val headerModifier = Modifier
            .weight(1f)
            .padding(start = DetailsIconEndGap)
        if (summary != null) {
            Paragraph(summary.childNodes(), formulas, headerModifier, htmlEnabled = true)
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
            element = Jsoup.parseBodyFragment(
                """
                <details open>
                  <summary><b>角色设定</b>（点击收起）</summary>
                  <p>折叠体内的正文，支持 <font color="red">HTML 白名单</font> 与嵌套块。</p>
                </details>
                """.trimIndent(),
            ).selectFirst("details")!!,
            formulas = emptyList(),
        )
    }
}
