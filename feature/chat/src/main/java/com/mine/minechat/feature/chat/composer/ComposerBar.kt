package com.mine.minechat.feature.chat.composer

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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.attachments.AttachmentChips
import com.mine.minechat.core.designsystem.theme.contextRingColors
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import dev.chrisbanes.haze.HazeState
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.koin.androidx.compose.koinViewModel

// 输入栏：气泡离屏幕左右 / 底部（键盘弹起时 0）恒 ComposerDimens.barMargin（2026-10-25 由 15 收到 10），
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

/**
 * 聊天输入栏气泡：附件行 + 多行输入框 + 底部按钮行（[ComposerBottomRow]），毛玻璃背景（可选）与居中装饰胶囊
 * 挖格线绘制（[drawDecorPillHole]；胶囊面视觉已移至胶囊节点自绘，作共享元素飞行端点）。
 * 2026-09-26 ④ B批拆包：草稿同步 [ComposerDraftSync]、气泡壳 [ComposerBubbleColumn]、输入框 [ComposerTextInput]。
 * 2026-10-13：[ComposerBindings] 捆绑包拆出本文件（守 300 行硬门）。
 */
@Composable
fun ComposerBar(
    draft: String,
    attachments: List<ChatMessagePart> = emptyList(),
    generating: Boolean = false,
    awaitingFirstToken: Boolean = false,
    bindings: ComposerBindings = ComposerBindings(),
    modifier: Modifier = Modifier,
    /** 只读模式（预览/无写入口）：发送/附件/模型/配置/停止点击全部吞掉；生成周期动效仍随 [generating] 画——纯指示。 */
    readOnly: Boolean = false,
    /** 胶囊手势开关（只读页关掉单击/双击/长按）。 */
    enablePillGestures: Boolean = true,
) {
    // 附件弹窗可见态：单击胶囊置 true，弹窗关闭/操作完成置 false
    var showAttachSheet by remember { mutableStateOf(false) }
    // 会话记忆页可见态删除（#55）：tile 点击改上抛跳 SessionMemoryRoute（全屏页，app 壳接线）
    // 子代理会话 sheet 可见态（配置区「子代理」块，T4）：同样先收附件弹窗
    var showSubagentSheet by remember { mutableStateOf(false) }
    // 提示词注入模式 sheet（#47）：绑定 tile 入口；tile 值与 sheet 共用同一 VM 实例
    var showPromptMode by remember { mutableStateOf(false) }
    // 生效配置（#47 快照制：会话 config 优先，新聊天态回退助手当前值）——配置区值源唯一流
    val promptModeViewModel: PromptModeViewModel = koinViewModel()
    val effectiveConfig by promptModeViewModel.effectiveConfig.collectAsStateWithLifecycle()
    // 子代理 tile 数量：与 SubagentSheet 共用同一 VM（同 nav entry 作用域）
    val subagentViewModel: SubagentViewModel = koinViewModel()
    val subagentChildren by subagentViewModel.children.collectAsStateWithLifecycle()
    // 输入框内部状态：以 ViewModel 的 draft 为源初始化，再用两条 effect 与其双向同步
    val textFieldState = rememberTextFieldState(initialText = draft)
    ComposerDraftSync(
        draft = draft,
        textFieldState = textFieldState,
        onDraftChange = bindings.onDraftChange,
        onLargePaste = bindings.onLargePaste,
    )
    // 上下文环（2026-10-25 自发送按钮迁到胶囊外沿缝上）：动画态在组合期建一次，
    // 扫弧值只在 draw 阶段读（见 ContextRingState）⇒ 每帧只重绘；生成中传 null 让位给四色描边
    val contextRingState = rememberContextRingState(bindings.contextRing)
    ComposerBubbleColumn(
        modifier = modifier,
        enableBlur = bindings.glassBlur,
        hazeState = bindings.hazeState,
        contextRing = if (generating) null else contextRingState,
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
            onModelClick = { if (!readOnly) bindings.onModelClick() },
            onAttachTap = { if (!readOnly) showAttachSheet = true },
            onPillDoubleClick = { if (enablePillGestures) bindings.onPillDoubleClick() },
            onPillLongClick = { if (enablePillGestures) bindings.onPillLongClick() },
            messageAnimation = bindings.messageAnimation,
            generating = generating,
            awaitingFirstToken = awaitingFirstToken,
            onSendClick = { if (!readOnly) bindings.onSendClick() },
            // readOnly 同吞停止点击：生成中按钮恒「停止图标」但纯指示
            onCancelGenerate = { if (!readOnly) bindings.onCancelGenerate() },
        )
        // 气泡底部留白：15dp
        Spacer(Modifier.height(ComposerDimens.barMargin))
    }

    AttachSheet(
        show = showAttachSheet,
        onPicked = bindings.onAddAttachments,
        onDismiss = { showAttachSheet = false },
        providerType = bindings.providerType,
        onThinkingSelect = bindings.onThinkingSelect,
        onThinkingConfigChange = bindings.onThinkingConfigChange,
        onCompressParamsChange = bindings.onCompressParamsChange,
        onSamplingChange = bindings.onSamplingChange,
        onCompressNow = bindings.onCompressNow,
        // 绑定 tile 入口改道（B5）：开本会话注入模式 sheet；助手绑定页导航由 sheet 内入口承接
        onBindingClick = { showPromptMode = true },
        // 工具 tile（2026-10-26）：页内左滑进工具详情页（本地工具 / MCP 两页签），内容由 app 层注入
        toolsPage = bindings.sessionToolsContent,
        // 记忆 tile（#55）：上抛跳 SessionMemoryRoute（会话记忆升格全屏页）
        onMemoryClick = bindings.onMemoryClick,
        onSubagentClick = { showSubagentSheet = true },
        effectiveConfig = effectiveConfig,
        subagentCount = subagentChildren.size,
    )

    // 子代理会话 sheet（T4 真会话化）：本会话名下的子代理会话列表 + 过程回放
    SubagentSheet(
        show = showSubagentSheet,
        viewModel = subagentViewModel,
        onDismiss = { showSubagentSheet = false },
        onOpenSubagent = bindings.onOpenSubagent,
    )

    // 提示词注入模式 sheet（#47）：本会话两选 + 本会话预设 + 出厂值入口
    PromptModeSheet(
        show = showPromptMode,
        onOpenAssistantBinding = bindings.onBindingClick,
        onDismiss = { showPromptMode = false },
        viewModel = promptModeViewModel,
    )
}

/**
 * 毛玻璃气泡壳：键盘态形变（弹起贴键盘 + 底部直角）+ hazeBlur/实底双路线 + 离屏合成挖胶囊格线
 * （同层再画上下文环，2026-10-25）。内容经 [content] 插槽注入（本件持 ColumnScope）。
 * 2026-09-26 ④ B批拆包自 [ComposerBar]。
 */
@Composable
private fun ComposerBubbleColumn(
    modifier: Modifier = Modifier,
    enableBlur: Boolean,
    hazeState: HazeState?,
    /** 上下文环动画态；null = 不画（生成中让位 / 窗口未知）。只填已用比例，缝本身保持透明。 */
    contextRing: ContextRingState?,
    content: @Composable ColumnScope.() -> Unit,
) {
    // 键盘贴合形变跟 imeH 连续联动（2026-10-14 键盘根治·次级）：旧布尔开关在首个 inset 步（~35px）瞬变
    // 15dp(≈39px) 底距 + 圆角→直角，每次开关各一下硬跳。改为 imeH 纯函数——与键盘同数值源逐帧收敛，
    // 零新增动画态：底距在前 15dp 当量 inset 内线性归零；底角半径在前 1 倍圆角当量内线性归零
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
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
    val surfaceStyle = surfaceStylePack(enableBlur && hazeState != null).composer
    // 上下文环两档色（输入/输出；无轨道档，2026-10-25）
    val ringColors = contextRingColors()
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
            .surface(surfaceStyle, bubbleShape, hazeState)
            .drawWithContent {
                // 先画气泡底面（填充/颗粒/描边）+ 内部内容（输入框、模型图标/胶囊节点/发送），
                // 再挖居中装饰胶囊的 1dp 格线环，最后在缝的正中叠上下文环（2026-10-25）
                drawContent()
                drawDecorPillHole()
                // 环只填「已用」段、空着仍透（无轨道）；读 Animatable ⇒ 扫弧每帧只重绘、不重组。
                // 必须排在 drawDecorPillHole 之后：Clear 会擦掉同层先前画的一切
                drawPillContextRing(decorPillRingGeometry(), contextRing, ringColors)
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
                // 上下文环：输入 50% + 输出 10%（默认 262000 窗口）——只填已用段，余下仍是胶囊缝；
                // bindings 不传 contextRing 即无环态（null = 不画）
                bindings = ComposerBindings(contextRing = ContextRingData(131_000, 26_200, 262_000)),
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}
