package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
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
import com.mine.minechat.core.designsystem.theme.glassBorderColor
import com.mine.minechat.core.designsystem.theme.glassHazeStyle
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node

// details 折叠卡私有尺寸（集中声明，design/claude/ui-rules.md §3.7）；圆角直接用 MaterialTheme.shapes.large（同代码块）
private val DetailsCardVerticalMargin = 4.dp
private val DetailsHeaderPadding = 10.dp
private val DetailsBodyInset = 12.dp
private val DetailsIconSize = 16.dp
private val DetailsIconEndGap = 8.dp
// details 折叠卡毛玻璃模糊半径（与代码块 CodeBlockBlurRadius 同值）
private val DetailsBlurRadius = 16.dp

/**
 * `<details>` 拆解结果（纯数据，JVM 可测）：首个 summary = 标题行，其余子节点 = 折叠体；
 * open 属性 = 默认展开（浏览器语义）。无 summary 时 [summary] 为 null，调用方回退默认文案。
 */
internal data class DetailsParts(
    val summary: Element?,
    val body: List<Node>,
    val openByDefault: Boolean,
)

/** 提取 details 的标题/折叠体/默认展开态；第二个及以后的 summary 按普通内容归入折叠体（HTML 规范只认首个）。 */
internal fun Element.detailsParts(): DetailsParts {
    val summary = children().firstOrNull { it.tagName().lowercase() == "summary" }
    return DetailsParts(
        summary = summary,
        body = childNodes().filter { it !== summary },
        openByDefault = hasAttr("open"),
    )
}

/**
 * 原生 HTML `<details>`+`<summary>` → Compose 折叠卡（方案②第二批）：
 * 标题行 = 旋转箭头 + summary 行内渲染（可含 HTML 白名单样式），点击整行展开/收起；
 * 折叠体逐子节点递归 [MarkdownBlock]（嵌套 details/代码块/列表皆可）。
 * 交互对齐现成折叠模式（ThinkingBlock：Chevron_Right 旋转 + rememberSaveable + animateContentSize）。
 * 外观对齐代码块玻璃风格：shapes.large 圆角，blur 开走 hazeBlur（tint=surfaceContainer）+ 玻璃描边，
 * 关走 outlineVariant 边框 + surfaceContainer 实底；唯一差别是无双击翻转（翻面背面操作区为代码块专属）。
 * 仅 htmlEnabled 时进入本组件；关闭时 TagDispatch 按历史行为剥壳留纯文本。
 * 2026-09-26 ④ B批拆包：标题行（旋转箭头 + summary 行内渲染/默认文案）拆 [DetailsHeaderRow]；玻璃外壳 + 折叠体留守。
 */
@Composable
internal fun MarkdownDetailsBlock(
    element: Element,
    formulas: List<String>,
    blur: Boolean = false,
    hazeState: HazeState? = null,
) {
    val parts = element.detailsParts()
    var expanded by rememberSaveable { mutableStateOf(parts.openByDefault) }
    val contour = MaterialTheme.shapes.large
    val glassStyle = glassHazeStyle(tint = MaterialTheme.colorScheme.surfaceContainer, blurRadius = DetailsBlurRadius)
    Surface(
        shape = contour,
        color = if (blur && hazeState != null) Color.Transparent else MaterialTheme.colorScheme.surfaceContainer,
        // 显式 contentColor：透明时 contentColorFor(Transparent) 推导不出 onSurface，正文会变黑（同 ThinkingBlock）
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (blur && hazeState != null) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = DetailsCardVerticalMargin)
            .then(
                // 毛玻璃：先 clip 圆角再 hazeBlur——hazeBlur 画矩形不认 shape（同 MessageBubble/ThinkingBlock）
                if (blur && hazeState != null) Modifier
                    .clip(contour)
                    .hazeBlur(HazeInput.Sources(hazeState), glassStyle)
                    .border(1.dp, glassBorderColor(), contour)
                else Modifier
            ),
    ) {
        Column(modifier = Modifier.animateContentSize()) {
            DetailsHeaderRow(
                summary = parts.summary,
                formulas = formulas,
                contour = contour,
                expanded = expanded,
                onToggle = { expanded = !expanded },
            )
            if (expanded) {
                // 块距走样式（#40，rikkahub DetailsBlock 子块默认 12dp）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = DetailsBodyInset, end = DetailsBodyInset, bottom = DetailsHeaderPadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    parts.body.forEach { MarkdownBlock(it, formulas, blur, hazeState, htmlEnabled = true) }
                }
            }
        }
    }
}

/**
 * 标题行：旋转箭头 + summary 行内渲染（无 summary 回退默认文案），整行点击展开/收起。
 * weight(1f) 在本件自身 RowScope 内求值（headerModifier 归一）。2026-09-26 ④ B批拆包自 [MarkdownDetailsBlock]。
 */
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
