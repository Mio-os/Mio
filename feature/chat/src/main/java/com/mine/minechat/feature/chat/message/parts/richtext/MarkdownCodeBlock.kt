package com.mine.minechat.feature.chat.message.parts.richtext

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.codeHighlightColors
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.LocalListAnchor
import com.mine.minechat.feature.chat.message.WindowY
import com.mine.minechat.feature.chat.message.reportBlockTop
import com.mine.minechat.core.designsystem.theme.glassBorderColor
import com.mine.minechat.core.designsystem.theme.glassHazeStyle
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur
import kotlinx.coroutines.launch

// 代码块私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7）
private val CodeBodyPaddingHorizontal = 12.dp
private val CodeBodyPaddingVertical = 10.dp
private val CodeFontSize = 12.sp
private val CodeLineHeight = 16.sp
private val BackFacePadding = 24.dp
private val CopyIconSize = 18.dp
private val CopyGap = 8.dp
// 代码块毛玻璃模糊半径（与思考卡/气泡一致）
private val CodeBlockBlurRadius = 16.dp

/**
 * Markdown 代码块（翻面卡片）：
 * 正面 = 代码内容，按 language 做语法着色（python / html+xml / json / kotlin / javascript 五个内建语法，
 * 其余语言与超长内容退化为纯文本）；无标题栏语言标识、无角落复制按钮。
 * 双击整块沿 Y 轴翻转 → 背面 = 操作按钮区（当前仅「复制」）。
 * 颜色对齐 MR HighlightCodeBlock（surfaceContainer 底 + outlineVariant 边框）。
 *
 * 翻面落位（2026-10-09，台账 #31）：翻面会把本条消息 item 的高度砍掉一大截，而 LazyList 的锚点是
 * 「首可见 item + 项内像素偏移」——偏移越界时测量端会把锚点让给**后一项**，此后翻回来也回不到原位。
 * 故翻面前向列表层请求一次落位（[LocalListAnchor]）：块顶在可见顶边之上时，把内容下移使块顶对齐
 * 可见顶边。依据「块顶屏幕位置在翻面中守恒」，一次补偿即永久正确，且块完整可见时零动作（零跳动）。
 * 滚动执行权不在本组件——一律经 [com.mine.minechat.feature.chat.message.ScrollDirector]。
 * @param language 语言标识（正面不展示，用于选语法着色；见 core:highlight）。
 */
@Composable
fun MarkdownCodeBlock(
    code: String,
    language: String,
    modifier: Modifier = Modifier,
    blur: Boolean = false,
    hazeState: HazeState? = null,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val rotation = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // 翻面落位：列表层未 provide（@Preview / 弹层内）时为 null ⇒ 自动空转，零副作用
    val listAnchor = LocalListAnchor.current
    val blockTop = remember { WindowY() }

    val showBack = rotation.value > 90f

    fun copyCode() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("code", code))
    }

    fun toggleFlip() {
        // 先落位再翻：块顶屏幕位置在翻面中守恒 ⇒ 发在动画前/后等价，不必等高度变化落地
        listAnchor?.alignTop(blockTop.value)
        scope.launch {
            rotation.animateTo(if (rotation.value > 90f) 0f else 180f, tween(durationMillis = 350))
        }
    }

    val contour = MaterialTheme.shapes.large
    val glassStyle = glassHazeStyle(tint = MaterialTheme.colorScheme.surfaceContainer, blurRadius = CodeBlockBlurRadius)
    Box(
        modifier = modifier
            .reportBlockTop(blockTop)
            .graphicsLayer {
                rotationY = rotation.value
                cameraDistance = 12f * density
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { toggleFlip() })
            }
            .then(
                if (blur && hazeState != null) Modifier
                    .clip(contour)
                    .hazeBlur(HazeInput.Sources(hazeState), glassStyle)
                    .border(1.dp, glassBorderColor(), contour)
                else Modifier
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, contour)
                    .clip(contour)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
            ),
    ) {
        if (!showBack) {
            // 正面：代码正文（按 language 语法着色）
            CodeBody(code = code, language = language)
        } else {
            // 背面：操作按钮，镜像回来使文字正向
            BackFace(onCopy = ::copyCode, modifier = Modifier.graphicsLayer { rotationY = 180f })
        }
    }
}

/** 正面：等宽字体代码正文，横向滚动、不换行；按 language 做语法着色，未收录语言/超长内容退化为纯文本。 */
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

/** 背面：操作按钮区（当前仅「复制」，后续留扩展位）。 */
@Composable
private fun BackFace(onCopy: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(BackFacePadding),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.clickable { onCopy() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = AppIcons.Chat_CopyOutline,
                contentDescription = stringResource(R.string.chat_copy),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(CopyIconSize),
            )
            Spacer(modifier = Modifier.size(CopyGap))
            Text(
                text = stringResource(R.string.chat_copy),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}