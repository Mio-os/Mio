package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.attachments.AttachmentChips
import com.mine.mio.core.designsystem.theme.contextRingColors
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.surfaceOuterShadows
import com.mine.mio.core.designsystem.theme.style.withoutOuterShadows
import dev.chrisbanes.haze.HazeState
import com.mine.mio.core.designsystem.theme.MioTheme

// 输入栏：气泡离屏幕左右 / 底部（键盘弹起时 0）恒 ComposerDimens.barMargin，
// 整体高度随输入内容自适应
private val composerBarCornerRadius = 24.dp
// 输入框最多撑到 5 行，超过后字段内部滚动
private const val inputMaxLines = 5
// 输入框（TextField）距气泡上/左/右：2dp（M3 自带 16dp 内容内边距，外层只留 2dp 窄缝）
private val inputFieldOuterPadding = 2.dp
// 附件行距气泡顶部：10dp（独立于输入框 2dp 窄缝，给待发送附件一排留白）
private val attachmentTopPadding = 10.dp
// 输入框底 → 下方按钮行 = 3dp
private val inputFieldBottomGap = 3.dp

// 聊天输入栏气泡：附件行 + 多行输入框 + 底部按钮行，含毛玻璃背景与居中装饰胶囊挖格线绘制。
// 左侧模型 chip；中间胶囊单击打开附件菜单，长按录音。
@Composable
fun ComposerBar(
    draft: String,
    attachments: List<ChatMessagePart> = emptyList(),
    generating: Boolean = false,
    awaitingFirstToken: Boolean = false,
    bindings: ComposerBindings = ComposerBindings(),
    modifier: Modifier = Modifier,
    // 只读模式（预览/无写入口）：发送/附件/模型/停止点击全部吞掉；生成周期动效仍随 generating 画。
    readOnly: Boolean = false,
    // 胶囊手势开关（只读页关掉单击/双击/长按）。
    enablePillGestures: Boolean = true,
) {
    // 附件弹窗可见态：单击胶囊置 true，弹窗关闭/操作完成置 false
    var showAttachSheet by remember { mutableStateOf(false) }
    // 输入框内部状态：以 ViewModel 的 draft 为源初始化，再用两条 effect 与其双向同步
    val textFieldState = rememberTextFieldState(initialText = draft)
    ComposerDraftSync(
        draft = draft,
        textFieldState = textFieldState,
        onDraftChange = bindings.onDraftChange,
        onLargePaste = bindings.onLargePaste,
    )
    // 上下文环：动画态在组合期建一次，
    // 扫弧值只在 draw 阶段读（见 ContextRingState）⇒ 每帧只重绘；生成中传 null 让位给四色描边
    val contextRingState = rememberContextRingState(bindings.contextRing)
    ComposerBubbleColumn(
        modifier = modifier,
        hazeState = bindings.hazeState,
        contextRing = if (generating) null else contextRingState,
    ) {
        // 待发送附件行：图片缩略图 / 文件图标 + 名称，可逐个移除（无附件时不占位）
        AttachmentChips(
            attachments = attachments,
            onRemove = bindings.onRemoveAttachment,
            modifier = Modifier.padding(top = attachmentTopPadding),
            sessionId = bindings.sessionId,
        )
        // 输入框：距气泡上/左/右 2dp，随内容自动撑开、5 行封顶后内部滚动
        ComposerTextInput(textFieldState = textFieldState)
        // 底部按钮行：吸收上缝（3dp）与气泡底边距（12dp），视觉位置不变，让居中胶囊拥有 47dp 纵向热区
        ComposerBottomRow(
            modelChip = {
                ModelChipMenu(
                    modelName = bindings.modelName,
                    models = bindings.chatModels,
                    currentModelId = bindings.currentModelId,
                    onSelect = { if (!readOnly) bindings.onModelSelect(it) },
                    hazeState = bindings.hazeState,
                )
            },
            onAttachTap = { if (!readOnly) showAttachSheet = !showAttachSheet },
            onPillDoubleClick = { if (enablePillGestures) bindings.onPillDoubleClick() },
            onPillVoiceStart = { if (enablePillGestures) bindings.onPillLongClick() },
            onPillVoiceEnd = { if (enablePillGestures) bindings.onPillLongPressEnd() },
            messageAnimation = bindings.messageAnimation,
            generating = generating,
            awaitingFirstToken = awaitingFirstToken,
            // 语音波形只在胶囊手势可用（非只读）时才有意义
            voiceState = if (enablePillGestures) bindings.voiceState else null,
            pillAmplitude = if (enablePillGestures) bindings.pillAmplitude else null,
            attachmentMenu = {
                AttachSheet(
                    show = showAttachSheet,
                    onPicked = bindings.onAddAttachments,
                    onDismiss = { showAttachSheet = false },
                    hazeState = bindings.hazeState,
                )
            },
            onSendClick = { if (!readOnly) bindings.onSendClick() },
            // 有内容即可发送（用户拍板）：生成中同一个键 = 入队，无内容时才是停止
            canSend = attachments.isNotEmpty() || draft.isNotBlank(),
            // readOnly 同吞停止点击：生成中按钮恒「停止图标」但纯指示
            onCancelGenerate = { if (!readOnly) bindings.onCancelGenerate() },
            topInset = inputFieldBottomGap,
            bottomInset = ComposerDimens.barMargin,
        )
    }


}

// 毛玻璃气泡壳：键盘态形变（弹起贴键盘 + 底部直角）+ hazeBlur/实底双路线 + 离屏合成挖胶囊格线；内容经插槽注入。
@Composable
private fun ComposerBubbleColumn(
    modifier: Modifier = Modifier,
    hazeState: HazeState?,
    // 上下文环动画态；null = 不画（生成中让位 / 窗口未知）。只填已用比例，缝本身保持透明。
    contextRing: ContextRingState?,
    content: @Composable ColumnScope.() -> Unit,
) {
    // 键盘贴合形变跟 imeH 连续联动；仅当聊天输入区持焦点时跟随 IME，防止点浮窗浏览器输入框时把底层主聊天框误顶起。
    var composerFocused by remember { mutableStateOf(false) }
    var imeWasShownWhileFocused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val rawImeBottomPx = WindowInsets.ime.getBottom(density)
    val imeBottomPx = if (composerFocused) rawImeBottomPx else 0
    // 收起软键盘或退后台时主动清空 Compose 输入框焦点，根治切后台再返回时系统擅自把软键盘重新顶起。
    LaunchedEffect(composerFocused, rawImeBottomPx > 0) {
        val imeVisible = rawImeBottomPx > 0
        if (!composerFocused) {
            imeWasShownWhileFocused = false
        } else if (imeVisible) {
            imeWasShownWhileFocused = true
        } else if (imeWasShownWhileFocused) {
            imeWasShownWhileFocused = false
            focusManager.clearFocus()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (composerFocused) {
            keyboardController?.hide()
            focusManager.clearFocus()
        }
    }
    val barMarginPx = with(density) { ComposerDimens.barMargin.toPx() }
    val cornerPx = with(density) { composerBarCornerRadius.toPx() }
    val bottomMargin = with(density) {
        (barMarginPx * (1f - (imeBottomPx / barMarginPx).coerceIn(0f, 1f))).toDp()
    }
    // 弹起后气泡底部渐变成直角（与键盘连成一体）；未弹起保持圆角——随 inset 连续过渡
    val bottomCornerDp = with(density) {
        (cornerPx * (1f - (imeBottomPx / cornerPx).coerceIn(0f, 1f))).toDp()
    }
    val bubbleShape = RoundedCornerShape(
        topStart = composerBarCornerRadius,
        topEnd = composerBarCornerRadius,
        bottomStart = bottomCornerDp,
        bottomEnd = bottomCornerDp,
    )
    // 表面风格（玻璃 = 毛玻璃采样；否则纯色质感 = 混色 + 磨砂颗粒 + 发丝描边），填充/描边全由 surface 收口
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
    // 上下文环两档色
    val ringColors = contextRingColors()
    // 背景离屏毛玻璃/挖孔层与前景输入/动画层彻底分离：
    // 居中装饰胶囊（ComposerDecorPill）旋转描边与输入光标仅重绘自身隔离层，绝不再每帧击穿整宽 Offscreen FBO 与 hazeBlur。
    Box(
        modifier = modifier
            .onFocusChanged { composerFocused = it.hasFocus }
            .navigationBarsPadding()
            .then(if (composerFocused) Modifier.imePadding() else Modifier)
            .padding(
                start = ComposerDimens.barMargin,
                end = ComposerDimens.barMargin,
                bottom = bottomMargin,
            )
            .fillMaxWidth()
            .surfaceOuterShadows(surfaceStyle, bubbleShape),
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .testTag("mio_chat_composer_surface")
                .clip(bubbleShape)
                // 挖 1dp 格线需要离屏合成：Clear 只作用在本背景层（气泡），不会捅穿到窗口根
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .surface(surfaceStyle.withoutOuterShadows(), bubbleShape, hazeState)
                .drawWithCache {
                    val ring = decorPillRingGeometry()
                    onDrawWithContent {
                        drawContent()
                        drawDecorPillHole(ring)
                        drawPillContextRing(ring, contextRing, ringColors)
                    }
                },
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(bubbleShape),
            content = content,
        )
    }
}

// 输入框本体：透明容器 + 5 行封顶内部滚动 + 占位提示。
@Composable
private fun ComposerTextInput(textFieldState: TextFieldState) {
    val inputTextStyle = MaterialTheme.typography.bodyLarge.copy(
        color = MaterialTheme.colorScheme.onSurface,
    )
    TextField(
        state = textFieldState,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mio_chat_input")
            .padding(
                start = inputFieldOuterPadding,
                end = inputFieldOuterPadding,
                top = inputFieldOuterPadding,
            ),
        textStyle = inputTextStyle,
        placeholder = {
            Text(
                text = stringResource(R.string.chat_input_hint),
                style = inputTextStyle,
                color = MaterialTheme.textColors.secondary,
            )
        },
        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = inputMaxLines),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ),
    )
}

@Preview(showBackground = true, widthDp = 400, heightDp = 800)
@Composable
private fun ComposerBarPreview() {
    MioTheme {
        Box(Modifier.fillMaxSize()) {
            ComposerBar(
                draft = "",
                // 上下文环：输入 50% + 输出 10%（默认 262000 窗口）——只填已用段，余下仍是胶囊缝；
                // bindings 不传 contextRing 即无环态（null = 不画）
                bindings = ComposerBindings(contextRing = ContextRingData(131_000, 26_200, 262_000)),
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}
