package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.contextRingColors
import com.mine.mio.core.designsystem.theme.style.LocalComposerSurfaceOverlay
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.attachments.AttachmentChips

// 键盘形变坡长（对齐底部圆角 24dp，用于将 IME 像素高度归一为 0..1 的 imeProgress）
private val composerImeCornerRamp = 24.dp
// 输入框最多撑到 5 行，超过后字段内部滚动
private const val inputMaxLines = 5
// 输入框距气泡上/左/右：2dp + 内部 16dp 留白
private val inputFieldOuterPadding = 2.dp
private val inputFieldContentPadding = 16.dp
// 附件行距气泡顶部：10dp（独立于输入框 2dp 窄缝，给待发送附件一排留白）
private val attachmentTopPadding = 10.dp
// 输入框底 → 下方按钮行 = 3dp
private val inputFieldBottomGap = 3.dp

// 聊天输入栏：保留完整 IME 焦点防护、键盘进度追踪、附件与底行动作，
// 输入舱外框、材质与形状 100% 委派给当前 StylePack.chatStageRenderer.ComposerChrome。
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
    // 上下文环：动画态在组合期建一次，扫弧值只在 draw 阶段读（见 ContextRingState）；生成中传 null 让位给四色描边
    val contextRingState = rememberContextRingState(bindings.contextRing)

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
    val rampPx = with(density) { composerImeCornerRamp.toPx() }.coerceAtLeast(1f)
    val imeProgress = (imeBottomPx / rampPx).coerceIn(0f, 1f)
    val chromeModifier = modifier
        .onFocusChanged { composerFocused = it.hasFocus }
        .navigationBarsPadding()
        .then(if (composerFocused) Modifier.imePadding() else Modifier)
    val ringColors = contextRingColors()
    val effectiveContextRing = if (generating) null else contextRingState
    val composerBottomInset = ComposerDimens.barMargin
    val sharpGeometry = MaterialTheme.mioShapes.isSharpGeometry
    val surfaceCutoutOverlay = remember(effectiveContextRing, ringColors, composerBottomInset, sharpGeometry) {
        Modifier.drawWithCache {
            val ring = decorPillRingGeometry(bottomInset = composerBottomInset)
            onDrawWithContent {
                drawContent()
                drawDecorPillHole(ring, sharpGeometry = sharpGeometry)
                drawPillContextRing(ring, effectiveContextRing, ringColors)
            }
        }
    }

    // 外层 Box 结构性持有焦点监听、底部导航栏与 IME 避让，确保任意自定义 ComposerChrome 均无法破坏 IME 焦点防护。
    Box(modifier = chromeModifier) {
        CompositionLocalProvider(LocalComposerSurfaceOverlay provides surfaceCutoutOverlay) {
            LocalMioStyleKit.current.chatStageRenderer.ComposerChrome(
                hazeState = bindings.hazeState,
                hasFocusedInput = composerFocused,
                imeProgress = imeProgress,
                modifier = Modifier,
                attachmentsSlot = {
                    // 待发送附件行：图片缩略图 / 文件图标 + 名称，可逐个移除（无附件时不占位）
                    AttachmentChips(
                        attachments = attachments,
                        onRemove = bindings.onRemoveAttachment,
                        modifier = Modifier.padding(top = attachmentTopPadding),
                        sessionId = bindings.sessionId,
                    )
                },
                inputSlot = {
                    // 输入框：距气泡上/左/右 2dp，随内容自动撑开、5 行封顶后内部滚动
                    ComposerTextInput(textFieldState = textFieldState)
                },
                bottomRowSlot = {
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
                        bottomInset = composerBottomInset,
                    )
                },
            )
        }
    }
}

// 输入框本体：透明容器 + 5 行封顶内部滚动 + 占位提示。
@Composable
private fun ComposerTextInput(textFieldState: TextFieldState) {
    val inputTextStyle = MaterialTheme.typography.bodyLarge.copy(
        color = MaterialTheme.styleColors.colorScheme.onSurface,
    )
    BasicTextField(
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
        cursorBrush = SolidColor(MaterialTheme.styleColors.colorScheme.primary),
        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = inputMaxLines),
        decorator = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(inputFieldContentPadding),
            ) {
                if (textFieldState.text.isEmpty()) {
                    Text(
                        text = stringResource(R.string.chat_input_hint),
                        style = inputTextStyle,
                        color = MaterialTheme.textColors.secondary,
                    )
                }
                innerTextField()
            }
        },
    )
}

@Preview(showBackground = true, widthDp = 400, heightDp = 800)
@Composable
private fun ComposerBarPreview() {
    MioTheme {
        Box(Modifier.fillMaxSize()) {
            ComposerBar(
                draft = "",
                bindings = ComposerBindings(contextRing = ContextRingData(131_000, 26_200, 262_000)),
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}
