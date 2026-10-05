package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.attachments.AttachmentChips
import com.mine.minechat.core.designsystem.theme.glassBorderColor
import com.mine.minechat.core.designsystem.theme.glassHazeStyle
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 输入栏：气泡离屏幕左右 / 底部（键盘弹起时 0）恒 ComposerDimens.barMargin，整体高度随输入内容自适应
private val composerBarCornerRadius = 24.dp
// 输入框最多撑到 5 行，超过后字段内部滚动
private const val inputMaxLines = 5
// 输入框（TextField）距气泡上/左/右：2dp（M3 自带 16dp 内容内边距，外层只留 2dp 窄缝）
private val inputFieldOuterPadding = 2.dp
// 附件行距气泡顶部：10dp（独立于输入框 2dp 窄缝，给待发送附件一排留白）
private val attachmentTopPadding = 10.dp
// 输入框底 → 下方按钮行 = 3dp
private val inputFieldBottomGap = 3.dp
// 毛玻璃（输入栏气泡）：模糊半径 12dp + 边框 1dp
private val inputBlurRadius = 12.dp
private val glassBorderWidth = 1.dp

/**
 * [ComposerBar] 及其附件弹窗配置区的「一次性捆绑包」（2026-09-26 ④ B批拆包）：ChatScreen 层装配的 composer
 * 专属回调/配置整体打包（ChatScaffoldContent 签名 30 参 → 13 参），构造与消费各一处、中间层零拆包转发。
 * 会话状态（draft/attachments/generating/awaitingFirstToken）不入包——随 uiState 逐参下发，包只装「接线」。
 */
data class ComposerBindings(
    val modelName: String = "",
    val hazeState: HazeState? = null,
    /** 毛玻璃效果（全局一闸，与消息侧玻璃同开关；原输入框独立开关已归一） */
    val glassBlur: Boolean = false,
    val messageAnimation: Boolean = false,
    // 附件弹窗·配置区（AttachSheet 紧凑配置块，数据 = 当前助手；语义见 ConfigSection）
    val configAssistant: Assistant? = null,
    val onSendClick: () -> Unit = {},
    val onCancelGenerate: () -> Unit = {},
    val onPillDoubleClick: () -> Unit = {},
    val onPillLongClick: () -> Unit = {},
    val onDraftChange: (String) -> Unit = {},
    val onAddAttachments: (List<ChatMessagePart>) -> Unit = {},
    val onRemoveAttachment: (Int) -> Unit = {},
    val onModelClick: () -> Unit = {},
    val onThinkingSelect: (Int) -> Unit = {},
    /** 自动压缩·摘要目标与保留比例（助手级参数，弹窗两个必填输入框即时写库；见 ConfigSection）。 */
    val onCompressParamsChange: (targetTokens: Int, keepPercent: Int) -> Unit = { _, _ -> },
    /** 自动压缩·「立即压缩」（阶段 4）：压当前显示会话，Skip / 失败均有 Snackbar 回音（见 [ChatCompressor]）。 */
    val onCompressNow: () -> Unit = {},
    val onThinkingMoreClick: () -> Unit = {},
    val onBindingClick: () -> Unit = {},
    val onLocalToolsClick: () -> Unit = {},
    val onMcpClick: () -> Unit = {},
)

/**
 * 聊天输入栏气泡：附件行 + 多行输入框 + 底部按钮行（[ComposerBottomRow]），毛玻璃背景（可选）与居中装饰胶囊
 * 挖格线绘制（[drawDecorPillHole]；胶囊面视觉已移至胶囊节点自绘，作共享元素飞行端点）。
 * 2026-09-26 ④ B批拆包：草稿同步 [ComposerDraftSync]、气泡壳 [ComposerBubbleColumn]、输入框 [ComposerTextInput]。
 */
@Composable
fun ComposerBar(
    draft: String,
    attachments: List<ChatMessagePart> = emptyList(),
    generating: Boolean = false,
    awaitingFirstToken: Boolean = false,
    bindings: ComposerBindings = ComposerBindings(),
    modifier: Modifier = Modifier,
) {
    // 附件弹窗可见态：单击胶囊置 true，弹窗关闭/操作完成置 false
    var showAttachSheet by remember { mutableStateOf(false) }
    // 输入框内部状态：以 ViewModel 的 draft 为源初始化，再用两条 effect 与其双向同步
    val textFieldState = rememberTextFieldState(initialText = draft)
    ComposerDraftSync(
        draft = draft,
        textFieldState = textFieldState,
        onDraftChange = bindings.onDraftChange,
    )
    ComposerBubbleColumn(
        modifier = modifier,
        enableBlur = bindings.glassBlur,
        hazeState = bindings.hazeState,
    ) {
        // 待发送附件行：图片缩略图 / 文件图标 + 名称，可逐个移除（无附件时不占位）
        AttachmentChips(
            attachments = attachments,
            onRemove = bindings.onRemoveAttachment,
            modifier = Modifier.padding(top = attachmentTopPadding),
        )
        // 输入框：距气泡上/左/右 2dp，随内容自动撑开、5 行封顶后内部滚动
        ComposerTextInput(textFieldState = textFieldState)
        Spacer(Modifier.height(inputFieldBottomGap))
        // 底部按钮行：模型图标（左）+ 胶囊热区（中）+ 发送/停止（右）
        ComposerBottomRow(
            modelName = bindings.modelName,
            onModelClick = bindings.onModelClick,
            onAttachTap = { showAttachSheet = true },
            onPillDoubleClick = bindings.onPillDoubleClick,
            onPillLongClick = bindings.onPillLongClick,
            messageAnimation = bindings.messageAnimation,
            generating = generating,
            awaitingFirstToken = awaitingFirstToken,
            onSendClick = bindings.onSendClick,
            onCancelGenerate = bindings.onCancelGenerate,
        )
        // 气泡底部留白：15dp
        Spacer(Modifier.height(ComposerDimens.barMargin))
    }

    AttachSheet(
        show = showAttachSheet,
        onPicked = bindings.onAddAttachments,
        onDismiss = { showAttachSheet = false },
        configAssistant = bindings.configAssistant,
        onThinkingSelect = bindings.onThinkingSelect,
        onCompressParamsChange = bindings.onCompressParamsChange,
        onCompressNow = bindings.onCompressNow,
        onThinkingMoreClick = bindings.onThinkingMoreClick,
        onBindingClick = bindings.onBindingClick,
        onLocalToolsClick = bindings.onLocalToolsClick,
        onMcpClick = bindings.onMcpClick,
    )
}

/**
 * 草稿双向同步：外部 draft（发送清空 / 新建会话清空）→ 灌回输入框；用户输入 → 上报 ViewModel。
 * 2026-09-26 ④ B批拆包自 [ComposerBar]（两条 effect 的相对声明序与原主件一致：先灌入后收集）。
 */
@Composable
private fun ComposerDraftSync(
    draft: String,
    textFieldState: TextFieldState,
    onDraftChange: (String) -> Unit,
) {
    // 外部草稿变化（发送清空 / 新建会话清空）→ 同步回输入框
    LaunchedEffect(draft) {
        if (textFieldState.text.toString() != draft) {
            textFieldState.setTextAndPlaceCursorAtEnd(draft)
        }
    }
    // 用户输入 → 上报 ViewModel，保持 draft 始终等于输入框内容
    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text }.collect { onDraftChange(it.toString()) }
    }
}

/**
 * 毛玻璃气泡壳：键盘态形变（弹起贴键盘 + 底部直角）+ hazeBlur/实底双路线 + 离屏合成挖胶囊格线。
 * 内容经 [content] 插槽注入（本件持 ColumnScope）。2026-09-26 ④ B批拆包自 [ComposerBar]。
 */
@Composable
private fun ComposerBubbleColumn(
    modifier: Modifier = Modifier,
    enableBlur: Boolean,
    hazeState: HazeState?,
    content: @Composable ColumnScope.() -> Unit,
) {
    // 键盘未弹起时离底 15dp；弹起后紧贴键盘（0dp）
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val bottomMargin = if (keyboardVisible) 0.dp else ComposerDimens.barMargin
    // 弹起后气泡底部改成直角（与键盘连成一体）；未弹起保持圆角
    val bubbleShape = if (keyboardVisible) {
        RoundedCornerShape(
            topStart = composerBarCornerRadius,
            topEnd = composerBarCornerRadius,
            bottomStart = 0.dp,
            bottomEnd = 0.dp,
        )
    } else {
        RoundedCornerShape(composerBarCornerRadius)
    }
    // 输入框毛玻璃样式（多彩毛玻璃：surfaceContainerLow 主题色 tint + 兜底 tint，blurRadius 12dp）
    val inputHazeStyle = glassHazeStyle(tint = MaterialTheme.colorScheme.surfaceContainerLow, blurRadius = inputBlurRadius)
    val containerBackground = if (enableBlur && hazeState != null) {
        Modifier.hazeBlur(
            input = HazeInput.Sources(hazeState),
            style = inputHazeStyle,
        )
    } else {
        Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)
    }
    // 生成周期动态动画（呼吸/旋转）已随胶囊面视觉下移 ComposerBottomRow 胶囊节点（共享元素端点自持动画）
    Column(
        modifier = modifier
            .navigationBarsPadding()
            .imePadding()
            .padding(
                start = ComposerDimens.barMargin,
                end = ComposerDimens.barMargin,
                bottom = bottomMargin,
            )
            .fillMaxWidth()
            .clip(bubbleShape)
            // 挖 1dp 格线需要离屏合成：Clear 只作用在本层（气泡），不会捅穿到窗口根
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .then(containerBackground)
            .then(
                if (enableBlur && hazeState != null) Modifier.border(glassBorderWidth, glassBorderColor(), bubbleShape) else Modifier
            )
            .drawWithContent {
                // 先画气泡底色 + 内部内容（输入框、模型图标/胶囊节点/发送），再挖居中装饰胶囊的 1dp 格线环
                drawContent()
                drawDecorPillHole()
            },
        content = content,
    )
}

/** 输入框本体：透明容器 + 5 行封顶内部滚动 + 占位提示。2026-09-26 ④ B批拆包自 [ComposerBar]。 */
@Composable
private fun ComposerTextInput(textFieldState: TextFieldState) {
    val inputTextStyle = MaterialTheme.typography.bodyLarge.copy(
        color = MaterialTheme.colorScheme.onSurface,
    )
    TextField(
        state = textFieldState,
        modifier = Modifier
            .fillMaxWidth()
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
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
    MineChatTheme {
        Box(Modifier.fillMaxSize()) {
            ComposerBar(
                draft = "",
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}
