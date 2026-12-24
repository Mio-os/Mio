package com.mine.mio.core.contentui.render

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.resolveBubbleTextSelectionColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.contentui.selection.inlineSelectionText
import com.mine.mio.core.contentui.selection.isInlineSelectionActive
import com.mine.mio.core.contentui.R
import dev.chrisbanes.haze.HazeState
import com.mine.mio.core.designsystem.theme.mioIcons

// 代码块私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7）
private val CodeBodyPaddingHorizontal = 12.dp
private val CodeBodyPaddingVertical = 10.dp
internal val CodeFontSize = 12.sp
internal val CodeLineHeight = 16.sp
private val CodeExpandButtonSize = Dimens.touchTargetMin
private val CodeExpandIconSize = 18.dp
private val CodeExpandInset = 6.dp
private const val CodeExpandBgAlpha = 0.78f

// Markdown 代码块：按 language 语法着色（未收录语言使用纯文本），长按整块 = 复制全文并浮出提示条。
// copyText 供工具弹层分段渲染或 HTML 原文复制；onExpand 仅对 HTML / Mermaid 提供右上角悬浮放大钮。
@Composable
fun MarkdownCodeBlock(
    code: String,
    language: String,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    copyText: String = code,
) {
    val previousRef = remember { arrayOfNulls<MarkdownCodeSource>(1) }
    val source = remember(code, language) {
        MarkdownCodeSource(language, code, previous = previousRef[0]).also { previousRef[0] = it }
    }
    MarkdownCodeBlock(source, modifier, hazeState, copyText)
}

@Composable
fun MarkdownCodeBlock(
    source: MarkdownCodeSource,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    copyText: String = source.code,
    onExpand: (() -> Unit)? = null,
    expandContentDescription: String? = null,
) {
    val context = LocalContext.current
    // 提示条通道直取全局态：
    // 没有根层提供的场合（@Preview）自动退化为本地态，照常静默/自渲染，调用点无需判空
    val snackbar = rememberAppSnackbarState()
    val copiedTip = stringResource(R.string.chat_copied)
    val latestCopyText by rememberUpdatedState(copyText)
    val longPressEnabled = LocalCodeLongPressEnabled.current
    val longPressOwnership = LocalCodeLongPressOwnership.current

    fun copyCode() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("code", latestCopyText))
        snackbar.show(copiedTip, AppSnackbarType.Success)
    }

    val copyOnLongPress = if (!longPressEnabled) {
        Modifier
    } else {
        Modifier.pointerInput(longPressOwnership) {
            awaitEachGesture {
                val down = awaitFirstDown()
                longPressOwnership?.claim(down.id)
                val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                held.consume()
                copyCode()
                waitForUpOrCancellation()?.consume()
            }
        }
    }
    val contour = MaterialTheme.shapes.large
    // 外观对齐色进风格槽（玻璃/纯色质感两族），填充/描边全由 surface 收口；
    // 再经「显示消息气泡」门（LocalMessageSurfaceVisible）——关 = 三档材质统一完全隐身
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.CodeBlock, hazeState).respectMessageSurface()
    // 代码块自带中性 CodeBlock 表面：若外层处于强调色实底用户气泡内，重置内容高亮与选区回中性色板，防止浅底白字。
    val neutralSelectionColors = resolveBubbleTextSelectionColors(MaterialTheme.colorScheme, usesPrimaryFill = false)
    Box(
        modifier = modifier.surface(style, contour, hazeState),
    ) {
        CompositionLocalProvider(
            LocalMarkdownContentColors provides null,
            LocalTextSelectionColors provides neutralSelectionColors,
        ) {
            Box(modifier = Modifier.fillMaxWidth().then(copyOnLongPress)) {
                CodeBody(source)
            }
            if (onExpand != null) {
                DisableSelection {
                    FloatingExpandAction(
                        onClick = onExpand,
                        contentDescription = expandContentDescription ?: stringResource(R.string.chat_html_open_fullscreen),
                        modifier = Modifier.align(Alignment.TopEnd).padding(CodeExpandInset),
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingExpandAction(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val bgColor = LocalSurfaceEngine.current
        .cardContainerColor(MaterialTheme.colorScheme.surfaceContainerHigh)
        .copy(alpha = CodeExpandBgAlpha)
    Box(
        modifier = modifier
            .size(CodeExpandButtonSize)
            .clip(CircleShape)
            .background(bgColor)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = AppIcons.Chat_Expand,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(CodeExpandIconSize),
        )
    }
}

// 代码正文：等宽字体、横向滚动、不换行；由 MarkdownCodeSource 后台单轨增量分词驱动。
// - 流式生成态（LocalBodyStreaming=true）：按 8 行冻结行组分叶 + graphicsLayer 隔离，追加仅重排最后 1~8 行；
// - 定稿态（历史/已落库消息）：直接收口为单组件 Text、零冗余 graphicsLayer，入屏节点数缩减 ~7 倍；
// >50 行继续保留预览折叠 + 全屏查看器。
@Composable
private fun CodeBody(source: MarkdownCodeSource) {
    val colors = MaterialTheme.codeHighlightColors
    val needsPreview = source.exceedsPreview
    val primaryColor = MaterialTheme.textColors.primary
    val streaming = LocalBodyStreaming.current
    var viewerCode by remember { mutableStateOf<String?>(null) }
    Column {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CodeBodyPaddingHorizontal, vertical = CodeBodyPaddingVertical)
                .horizontalScroll(rememberScrollState()),
        ) {
            if (source.previewLines.lineCount == 0) {
                Text(
                    text = "",
                    fontFamily = FontFamily.Monospace,
                    fontSize = CodeFontSize,
                    lineHeight = CodeLineHeight,
                    softWrap = false,
                    color = primaryColor,
                )
            } else if (!streaming) {
                val selecting = isInlineSelectionActive()
                val viewport = LocalContentViewport.current
                val density = LocalDensity.current
                val fontResolver = LocalFontFamilyResolver.current
                val layoutDirection = LocalLayoutDirection.current
                val layoutKey = CodeBlockLayoutKey(
                    language = source.language,
                    preview = source.preview,
                    colors = colors,
                    primaryColor = primaryColor,
                    density = density.density,
                    fontScale = density.fontScale,
                    layoutDirection = layoutDirection,
                    fontFamilyResolver = fontResolver,
                )
                if (!selecting && viewport != null) {
                    val cached = remember(layoutKey, source.previewLines) {
                        CodeBlockLayoutCache.getOrMeasure(
                            key = layoutKey,
                            lines = source.previewLines,
                            fontSize = CodeFontSize,
                            lineHeight = CodeLineHeight,
                            density = density,
                        )
                    }
                    // 语义树仅暴露无语法着色 SpanStyle 的纯文本，避免无障碍开启时将数百个颜色 Span 转换为 SpannableString 并跨进程序列化。
                    val plainSemanticsText = remember(source.preview) { AnnotatedString(source.preview) }
                    val cullHolder = remember { CodeBlockCullHolder() }
                    cullHolder.bind(cached)
                    val widthDp = with(density) { cached.widthPx.toDp() }
                    val heightDp = with(density) { cached.heightPx.toDp() }
                    Spacer(
                        modifier = Modifier
                            .size(widthDp, heightDp)
                            .semantics { this.text = plainSemanticsText }
                            .then(CodeBlockViewportCullElement(cullHolder, viewport, primaryColor)),
                    )
                } else {
                    val settledText = remember(layoutKey, source.previewLines) {
                        CodeBlockLayoutCache.get(layoutKey)?.text
                            ?: buildLineAnnotatedString(source.previewLines, 0, source.previewLines.lineCount, colors)
                    }
                    val selection = inlineSelectionText(settledText)
                    Text(
                        text = selection?.text ?: settledText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = CodeFontSize,
                        lineHeight = CodeLineHeight,
                        softWrap = false,
                        color = primaryColor,
                        modifier = selection?.modifier ?: Modifier,
                        onTextLayout = selection?.onTextLayout ?: {},
                    )
                }
            } else {
                val groups = rememberHighlightedLineGroups(source.previewLines, colors)
                Column {
                    groups.forEachIndexed { index, group ->
                        val isFrozen = index < groups.lastIndex || needsPreview
                        key(group.startLine) {
                            CodeLineGroupText(
                                group = group,
                                frozen = isFrozen,
                                color = primaryColor,
                            )
                        }
                    }
                }
            }
        }
        if (needsPreview) {
            DisableSelection { CodePreviewFooter(totalLines = source.totalLines, onClick = { viewerCode = source.code }) }
        }
    }
    viewerCode?.let { CodeViewerScreen(code = it, language = source.language, onDismiss = { viewerCode = null }) }
}

@Composable
private fun CodeLineGroupText(
    group: HighlightedLineGroup,
    frozen: Boolean,
    color: Color,
) {
    val selection = inlineSelectionText(group.text)
    val layerModifier = if (frozen) Modifier.graphicsLayer() else Modifier
    Text(
        text = selection?.text ?: group.text,
        fontFamily = FontFamily.Monospace,
        fontSize = CodeFontSize,
        lineHeight = CodeLineHeight,
        softWrap = false,
        color = color,
        modifier = layerModifier.then(selection?.modifier ?: Modifier),
        onTextLayout = selection?.onTextLayout ?: {},
    )
}

// 预览行数 = 一屏代码（探针实测 50 行 ≤2.5ms，回屏预算内）
internal const val CodePreviewLines = 50

// 预览底部「查看完整代码（N 行）」按钮
@Composable
private fun CodePreviewFooter(totalLines: Int, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = CodeBodyPaddingVertical),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.chat_code_view_full, totalLines),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.link,
        )
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = null,
            tint = MaterialTheme.textColors.link,
            modifier = Modifier.size(MaterialTheme.mioIcons.sm),
        )
    }
}

private class CodeBlockCullHolder {
    var cached: CachedCodeBlockLayout? = null
    var originY: Float = Float.NaN
    var recordedTop: Float = Float.POSITIVE_INFINITY
    var recordedBottom: Float = Float.NEGATIVE_INFINITY
    var recordedAll: Boolean = false
    var drawNode: CodeBlockViewportCullNode? = null

    fun bind(next: CachedCodeBlockLayout) {
        if (cached !== next) {
            cached = next
            recordedTop = Float.POSITIVE_INFINITY
            recordedBottom = Float.NEGATIVE_INFINITY
            recordedAll = false
            drawNode?.invalidateDraw()
        }
    }

    fun recordWindow(cullWindow: ClosedFloatingPointRange<Float>?, totalHeightPx: Float) {
        if (cullWindow == null || (cullWindow.start <= 0f && cullWindow.endInclusive >= totalHeightPx)) {
            recordedAll = true
            recordedTop = Float.NEGATIVE_INFINITY
            recordedBottom = Float.POSITIVE_INFINITY
        } else {
            recordedAll = false
            recordedTop = cullWindow.start
            recordedBottom = cullWindow.endInclusive
        }
    }
}

private data class CodeBlockViewportCullElement(
    val holder: CodeBlockCullHolder,
    val viewport: ContentViewport?,
    val primaryColor: Color,
) : ModifierNodeElement<CodeBlockViewportCullNode>() {
    override fun create(): CodeBlockViewportCullNode =
        CodeBlockViewportCullNode(holder, viewport, primaryColor)

    override fun update(node: CodeBlockViewportCullNode) {
        val changed = node.holder !== holder || node.viewport !== viewport || node.primaryColor != primaryColor
        if (node.holder !== holder) {
            if (node.holder.drawNode === node) node.holder.drawNode = null
            node.holder = holder
            holder.drawNode = node
        }
        node.viewport = viewport
        node.primaryColor = primaryColor
        if (changed) node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "codeBlockViewportCull"
    }
}

private class CodeBlockViewportCullNode(
    var holder: CodeBlockCullHolder,
    var viewport: ContentViewport?,
    var primaryColor: Color,
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode {
    override fun onAttach() {
        holder.drawNode = this
    }

    override fun onDetach() {
        if (holder.drawNode === this) holder.drawNode = null
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val vp = viewport ?: return
        val layout = holder.cached ?: return
        val topY = coordinates.positionInWindow().y
        holder.originY = topY
        if (layout.chunks.size <= 1) return
        if (
            needsProseRedrawForViewport(
                recordedAll = holder.recordedAll,
                recordedTop = holder.recordedTop,
                recordedBottom = holder.recordedBottom,
                totalHeightPx = layout.heightPx.toFloat(),
                viewportBounds = vp.boundsInWindow(),
                originYInWindow = topY,
            )
        ) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        val layout = holder.cached
        if (layout == null) {
            drawContent()
            return
        }
        if (layout.chunks.size <= 1) {
            holder.recordedAll = true
            drawText(textLayoutResult = layout.layout, color = primaryColor)
            drawContent()
            return
        }
        val cullWindow = computeProseCullWindowLocalY(
            viewportBounds = viewport?.boundsInWindow(),
            originYInWindow = holder.originY,
        )
        holder.recordWindow(cullWindow, layout.heightPx.toFloat())
        for (chunk in layout.chunks) {
            if (!isProseOpVisible(chunk.topY, chunk.bottomY, cullWindow)) continue
            drawText(
                textLayoutResult = chunk.layout,
                color = primaryColor,
                topLeft = Offset(0f, chunk.topY),
            )
        }
        drawContent()
    }
}
