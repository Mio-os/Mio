package com.mine.minechat.feature.chat.message.parts

import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.message.FrameGeometryProbe
import com.mine.minechat.feature.chat.message.rememberGeoNode
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownText
import dev.chrisbanes.haze.HazeState

/**
 * 正文容器：Markdown 富文本渲染（对齐 MR richtext）。
 * 颜色走所在气泡 Surface 的 [LocalContentColor]（用户气泡 onPrimaryContainer / 助手气泡 onSurface），
 * 行内代码 / 链接 / 引用等结构色由 [MarkdownText] 内部走主题槽位。
 * [blur] / [hazeState] 透传给正文里嵌的代码块，使其在毛玻璃开启时同样以真·毛玻璃渲染。
 * [htmlEnabled]（偏好·渲染·HTML）开启时正文里的原生 HTML 标签按白名单渲染（见 [MarkdownText]）。
 */
@Composable
fun TextPart(
    content: String,
    modifier: Modifier = Modifier,
    blur: Boolean = false,
    hazeState: HazeState? = null,
    markdownEnabled: Boolean = true,
    latexEnabled: Boolean = true,
    htmlEnabled: Boolean = false,
    /** TODO(debug) 仅取证用（结案后删）：本块是否为**助手**正文。见下方埋点注释。 */
    isAssistantBody: Boolean = false,
) {
    // TODO(debug) 时序取证（结案后删）：正文块**首次组合**那一刻 —— 判别关键点之二。
    //
    // ⚠ 必须用 isAssistantBody 限流：TextPart 被 AssistantBodyBubble 与 UserBodyBubble **共用**，
    // 不设闸则用户自己发出的气泡也会打 ④（实测症状：无思考环节的那一轮却在 +2ms 出现 ④）。
    // 只认助手侧，④ 才等于「回答开始出现」。
    if (isAssistantBody) {
        // 用 LaunchedEffect(Unit) 而非 SideEffect：后者每重组跑一次，读不到「首次组合」语义。
        LaunchedEffect(Unit) {
            ThinkingTimeline.answerFirstFrame(content.length)
            FrameGeometryProbe.noteAnswerFirstFrame()
        }
    }
    // TODO(debug) 时序取证（结案后删）：后续 chunk（存在即「不是一次给完」，并给出首帧之后的增长时刻）
    if (isAssistantBody) {
        LaunchedEffect(content) { ThinkingTimeline.answerChunk(content.length) }
    }
    // TODO(debug) 几何取证（结案后删）：正文块自身高度 —— 回答「f=0 那帧的高度增量是否出自它」
    // 直接量 TextPart 根节点（不含气泡 Surface 的 padding）⇒ 得到「正文纯内容高度」曲线。
    val geoNode = if (isAssistantBody) rememberGeoNode(FrameGeometryProbe.LABEL_ANSWER) else null
    MarkdownText(
        content = content,
        color = LocalContentColor.current,
        modifier = if (geoNode != null) modifier.then(geoNode.modifier()) else modifier,
        blur = blur,
        hazeState = hazeState,
        markdownEnabled = markdownEnabled,
        latexEnabled = latexEnabled,
        htmlEnabled = htmlEnabled,
    )
}

@Preview(showBackground = true)
@Composable
private fun TextPartPreview() {
    MineChatTheme {
        MarkdownText(
            "## 标题\n这是 **粗体** 与 *斜体* 与 `行内代码`。\n" +
                "- 列表项一\n- 列表项二\n\n> 引用文字\n\n```kotlin\nval x = 1\n```\n\n" +
                "行内公式 \$E = mc^2\$ 混排在正文里。\n\n大公式：\n\$\$\n" +
                "\\int_{-\\infty}^{\\infty} e^{-x^2} \\, dx = \\sqrt{\\pi}\n\$\$"
        )
    }
}