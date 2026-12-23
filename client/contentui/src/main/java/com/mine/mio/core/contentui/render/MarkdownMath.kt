package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.parser
import android.util.Log
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.takeOrElse
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.core.renderengine.latex.LatexInlineMeasurer
import com.mine.mio.core.contentui.BuildConfig
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.html.GeneratingProvider
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.LinkMap
import org.intellij.markdown.parser.MarkdownParser
import java.net.URI

private const val TAG = "MioMarkdown"
private val DefaultInlineMathFontSize = 16.sp

internal fun AnnotatedString.Builder.appendMathInline(
    latex: String,
    inlineContents: MutableMap<String, InlineTextContent>,
    measurer: LatexInlineMeasurer,
    textStyle: TextStyle,
    color: Color,
) {
    val key = "math:$latex"
    val alternateText = "\$$latex\$"
    if (inlineContents.containsKey(key)) {
        appendInlineContent(key, alternateText)
        return
    }
    // 占位与实际渲染同源测量（引擎内置 LRU 缓存）；预估字号与正文一致，高瘦公式（分式/根号）不溢出
    val resolvedFont = textStyle.fontSize.takeOrElse { DefaultInlineMathFontSize }
    val content = measurer.inlineContent(latex, resolvedFont, color)
    if (content != null) {
        appendInlineContent(key, alternateText)
        inlineContents[key] = content
    } else {
        // 测量失败（空/非法 latex）→ 字面量降级，绝不静默吞公式（旧引擎此处为 0×0 占位不可见）
        // 留痕为取证面（接全局 ProbeGate；R8 不剥 android.util.Log——AGP 默认规则无剥离，此行必须自带闸）
        if (ProbeGate.uiPerfOn) {
            Log.d(TAG, "======== INLINE: latex=[$latex] measure FAILED → literal fallback")
        }
        append(latex)
    }
}
