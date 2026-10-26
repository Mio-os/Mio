package com.mine.minechat.feature.chat.message.parts.richtext

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.theme.codeHighlightColors
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import com.mine.minechat.feature.chat.message.parts.respectMessageSurface
import com.mine.minechat.feature.chat.R
import dev.chrisbanes.haze.HazeState

// 代码块私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7）
private val CodeBodyPaddingHorizontal = 12.dp
private val CodeBodyPaddingVertical = 10.dp
private val CodeFontSize = 12.sp
private val CodeLineHeight = 16.sp

/**
 * Markdown 代码块（二十拍 2026-10-18：翻面退役，长按即复制）：
 * 代码内容按 language 做语法着色（python / html+xml / json / kotlin / javascript 五个内建语法，
 * 其余语言与超长内容退化为纯文本）；无标题栏语言标识、无角落复制按钮。
 * **长按整块 = 复制全文**，屏幕顶部浮出绿条「已复制」（宿主 = app 根层 `AppSnackbarRoot` 的唯一一处，
 * 2026-10-26 全局单宿主化；本块只经 `rememberAppSnackbarState()` 发条）。
 *
 * 翻面（双击 Y 轴翻转 → 背面复制钮）连同翻面落位（[com.mine.minechat.feature.chat.message.ListAnchor]
 * / ShiftContent 整链）一并退役：它是最后一个「内容上滚」例外——方向语义随十八拍统一为全顶锚后，
 * 翻面的高度砍半 + 落位补偿 = 乱窜家族最后的残留源；长按复制少一步、零动画、零滚动干预。
 * 外观走表面风格槽 codeBlock（玻璃 = 毛玻璃采样；否则纯色质感 = 混色 + 颗粒 + 发丝描边）。
 * @param language 语言标识（不展示，用于选语法着色；见 core:highlight）。
 * @param copyText 长按复制取用的全文（默认同 [code]）。工具弹层分段渲染时**只铺当前页**，
 *   但复制仍须拿到整段原文——这就是该参数的唯一用途（不改变既有调用方的语义）。
 */
@Composable
fun MarkdownCodeBlock(
    code: String,
    language: String,
    modifier: Modifier = Modifier,
    blur: Boolean = false,
    hazeState: HazeState? = null,
    copyText: String = code,
) {
    val context = LocalContext.current
    // 提示条通道直取全局态（2026-10-26 全局单宿主化，宿主在 app 根层 AppSnackbarRoot）：
    // 没有根层提供的场合（@Preview）自动退化为本地态，照常静默/自渲染，调用点无需判空
    val snackbar = rememberAppSnackbarState()
    val copiedTip = stringResource(R.string.chat_copied)

    fun copyCode() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("code", copyText))
        snackbar.show(copiedTip, AppSnackbarType.Success)
    }

    val contour = MaterialTheme.shapes.large
    // 外观对齐色进风格槽（玻璃/纯色质感两族），填充/描边全由 surface 收口；
    // 再经「显示消息气泡」门（LocalMessageSurfaceVisible）——关 = 颗粒态完全隐身 / 玻璃态无色玻璃
    val style = surfaceStylePack(blur && hazeState != null).codeBlock.respectMessageSurface()
    Box(
        modifier = modifier
            // 长按即复制（手指拖动自然取消 = 与列表滚动零冲突）
            .pointerInput(Unit) {
                detectTapGestures(onLongPress = { copyCode() })
            }
            .surface(style, contour, hazeState),
    ) {
        CodeBody(code = code, language = language)
    }
}

/** 代码正文：等宽字体、横向滚动、不换行；按 language 做语法着色，未收录语言/超长内容退化为纯文本。 */
@Composable
private fun CodeBody(code: String, language: String) {
    val colors = MaterialTheme.codeHighlightColors
    // 着色异步化（2026-10-05）：主线程零 tokenize——缓存命中/空串/超长 = 同步终值；未命中先纯文本
    // 占位（新代码即时可见）、Default 侧补色（流式着色滞后 1~2 帧，详见 [rememberHighlightedAsync]）
    val highlighted = rememberHighlightedAsync(code = code, language = language, colors = colors)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CodeBodyPaddingHorizontal, vertical = CodeBodyPaddingVertical),
    ) {
        Text(
            text = highlighted.value,
            fontFamily = FontFamily.Monospace,
            fontSize = CodeFontSize,
            lineHeight = CodeLineHeight,
            // 未被 span 覆盖的文本（即 plain token）继承正文色
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        )
    }
}
