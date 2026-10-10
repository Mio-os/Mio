package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.parts.richtext.parseCssColor
import com.mine.minechat.feature.chat.message.parts.richtext.readableTextColor

/**
 * ② 原生渲染的 Compose 面（台账 T9 翻译壳 + T10 CSS/视图态）：[RichHtmlBlock] 树 → 组合树。
 *
 * 刻意**薄**：树已携带全部结构/样式决定（翻译器纯函数可测），此处只做机械映射。
 * T10 增量：
 *  - CSS 子集落地——盒子走 [Modifier.richCssBox]、文本走 [TextStyle.withRichCss] 并经
 *    [ProvideTextStyle] 向后代**继承**（em 乘法语义天然成立）；`:hover` → 按压态视觉互换
 *    （D14：移动端无悬停）；
 *  - details/summary 视图态折叠（D14）：[AppIcons.Chevron_Right] 旋转箭头先例对齐正文
 *    [MarkdownDetails]；
 *  - 行内新增 style 属性通道字段（background-color / font-size em）。
 */
@Composable
internal fun RichHtmlContent(blocks: List<RichHtmlBlock>, modifier: Modifier = Modifier) {
    CompositionLocalProvider(
        LocalTextStyle provides MaterialTheme.typography.bodyMedium,
    ) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(RichHtmlGap)) {
            blocks.forEach { block ->
                RichHtmlBlockView(block)
            }
        }
    }
}

@Composable
private fun RichHtmlBlockView(block: RichHtmlBlock) {
    when (block) {
        is RichHtmlBlock.Container -> containerView(block)
        is RichHtmlBlock.Paragraph -> paragraphView(block.runs, block.css)
        is RichHtmlBlock.TextBlock -> paragraphView(block.runs, block.css)
        is RichHtmlBlock.Heading -> headingView(block)
        is RichHtmlBlock.ListBlock -> listView(block)
        RichHtmlBlock.Divider -> HorizontalDivider(
            modifier = Modifier.padding(vertical = 2.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        is RichHtmlBlock.Preformatted -> Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Text(
                text = block.text,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
        is RichHtmlBlock.Quote -> quoteView(block)
        is RichHtmlBlock.Details -> detailsView(block)
        is RichHtmlBlock.Table -> tableView(block)
    }
}

/** 容器：盒子修饰 + flex 行列 + gap + 文本属性经 ProvideTextStyle 继承 + 按压态互换。 */
@Composable
private fun containerView(block: RichHtmlBlock.Container) {
    val scheme = MaterialTheme.colorScheme
    val ambient = LocalTextStyle.current
    val cssBlock = block.css
    val css = cssBlock?.normal
    val inherited = css?.let { ambient.withRichCss(it, scheme, scheme.surface.luminance()) } ?: ambient
    val pressedStyle = cssBlock?.pressed
    val interaction = remember { MutableInteractionSource() }
    val modifier = when {
        cssBlock == null -> Modifier
        pressedStyle == null -> Modifier.richCssBox(cssBlock.normal)
        else -> {
            val pressed by interaction.collectIsPressedAsState()
            Modifier
                .richCssBox(if (pressed) pressedStyle else cssBlock.normal)
                .clickable(interactionSource = interaction, indication = null, onClick = {})
        }
    }
    ProvideTextStyle(inherited) {
        if (css?.flexDirection == CssFlexDirection.Row) {
            Row(
                modifier = modifier,
                horizontalArrangement = css.gapPx?.dp?.let { Arrangement.spacedBy(it) } ?: Arrangement.Start,
            ) {
                block.children.forEach { RichHtmlBlockView(it) }
            }
        } else {
            Column(
                modifier = modifier,
                verticalArrangement = css?.gapPx?.dp?.let { Arrangement.spacedBy(it) }
                    ?: Arrangement.spacedBy(RichHtmlGap),
            ) {
                block.children.forEach { RichHtmlBlockView(it) }
            }
        }
    }
}

/** 段落/裸文本：文本属性盖 TextStyle；有盒子面则包 Box（背景含内距区 = CSS padding box 语义）。 */
@Composable
private fun paragraphView(runs: List<RichTextRun>, css: RichCssBlockStyle?) {
    val scheme = MaterialTheme.colorScheme
    val ambient = LocalTextStyle.current
    val normal = css?.normal
    val style = normal?.let { ambient.withRichCss(it, scheme, scheme.surface.luminance()) } ?: ambient
    val text = richAnnotated(runs)
    if (normal != null && normal.hasBoxVisuals()) {
        Box(modifier = Modifier.richCssBox(normal)) {
            Text(text = text, style = style)
        }
    } else {
        Text(text = text, style = style)
    }
}

@Composable
private fun headingView(block: RichHtmlBlock.Heading) {
    val scheme = MaterialTheme.colorScheme
    val ambient = LocalTextStyle.current
    val base = headingStyle(block.level)
    val style = block.css?.normal?.let { base.withRichCss(it, scheme, scheme.surface.luminance()) } ?: base
    Text(text = richAnnotated(block.runs), style = style)
}

@Composable
private fun listView(block: RichHtmlBlock.ListBlock) {
    val scheme = MaterialTheme.colorScheme
    val ambient = LocalTextStyle.current
    val style = block.css?.normal?.let { ambient.withRichCss(it, scheme, scheme.surface.luminance()) } ?: ambient
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        block.items.forEachIndexed { index, runs ->
            Text(
                text = richAnnotated(runs, prefix = if (block.ordered) "${index + 1}. " else "• "),
                style = style,
            )
        }
    }
}

@Composable
private fun quoteView(block: RichHtmlBlock.Quote) {
    val scheme = MaterialTheme.colorScheme
    val ambient = LocalTextStyle.current
    val css = block.css?.normal
    val inherited = css?.let { ambient.withRichCss(it, scheme, scheme.surface.luminance()) } ?: ambient
    ProvideTextStyle(inherited) {
        Row(Modifier.height(IntrinsicSize.Min).let { m -> css?.let { m.richCssBox(it) } ?: m }) {
            Box(
                Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.outlineVariant),
            )
            Spacer(Modifier.width(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(RichHtmlGap)) {
                block.children.forEach { RichHtmlBlockView(it) }
            }
        }
    }
}

/** 视图态折叠（D14）：整行点击切换；箭头旋转对齐正文 [MarkdownDetails] 先例；T13 无障碍 = 点击语义 + 折叠态播报。 */
@Composable
private fun detailsView(block: RichHtmlBlock.Details) {
    var open by remember { mutableStateOf(block.open) }
    val rotation by animateFloatAsState(targetValue = if (open) 90f else 0f, label = "details")
    val toggleLabel = stringResource(R.string.chat_rich_details_toggle)
    val stateLabel = stringResource(if (open) R.string.chat_rich_details_expanded else R.string.chat_rich_details_collapsed)
    Column(modifier = Modifier.let { m -> block.css?.normal?.let { m.richCssBox(it) } ?: m }) {
        Row(
            modifier = Modifier
                .clickable(onClickLabel = toggleLabel) { open = !open }
                .semantics { stateDescription = stateLabel }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = AppIcons.Chevron_Right,
                contentDescription = null,
                modifier = Modifier.size(16.dp).rotate(rotation),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = richAnnotated(block.summary),
                style = LocalTextStyle.current.copy(fontWeight = FontWeight.Medium),
            )
        }
        if (open) {
            Column(verticalArrangement = Arrangement.spacedBy(RichHtmlGap)) {
                block.children.forEach { RichHtmlBlockView(it) }
            }
        }
    }
}

@Composable
private fun tableView(block: RichHtmlBlock.Table) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        block.rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.cells.forEach { cell ->
                    Text(
                        text = richAnnotated(cell),
                        style = if (row.header) {
                            LocalTextStyle.current.copy(fontWeight = FontWeight.Bold)
                        } else {
                            LocalTextStyle.current
                        },
                    )
                }
            }
        }
    }
}

private val RichHtmlGap = 6.dp
