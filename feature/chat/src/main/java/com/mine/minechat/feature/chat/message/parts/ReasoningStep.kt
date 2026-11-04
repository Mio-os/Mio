package com.mine.minechat.feature.chat.message.parts

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.ListTouchFlag
import com.mine.minechat.feature.chat.message.LocalListAnchor
import com.mine.minechat.feature.chat.message.LocalRenderCommitTick
import com.mine.minechat.feature.chat.message.rememberReadingToken
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.designsystem.icon.AppIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

/** 思考步骤三态：收起 / 预览（生成中自动预览、底部渐变淡出）/ 展开。 */
private enum class ReasoningCardState(val expanded: Boolean) {
    Collapsed(false), Preview(true), Expanded(true),
}

/** 取思考原文里「整行加粗标题」（最后一条）作为动态标题，无则返回 null。 */
private val THINKING_TITLE_REGEX = Regex("""^\*\*(.+?)\*\*\s*$""", RegexOption.MULTILINE)
private fun String.extractThinkingTitle(): String? =
    THINKING_TITLE_REGEX.findAll(this).lastOrNull()?.groupValues?.get(1)?.trim()

private fun initialSeconds(part: ChatMessagePart.Thinking): Float {
    if (part.createdAt <= 0L) return 0f
    val end = part.finishedAt ?: System.currentTimeMillis()
    return ((end - part.createdAt) / 1000f).coerceAtLeast(0f)
}

private fun formatDuration(seconds: Float): String = String.format(Locale.US, "%.1fs", seconds)

/**
 * 单个思考步骤：灯泡图标 + 动态标题 / 实时耗时 + 三态预览。
 * 生成中自动进入「预览」并实时计时、内容尾部渐变淡出、限高 100dp；生成完自动收起（手动展开则不收回）。
 * 高速推流防护：内容变化同拍打 [RenderCommitTick]（思考无 artifact 回灌处，脉冲由此补，
 * 列表钉底电平才能 pending 在增长自己那次测量里）；预览尾部钉住改 [ReasoningPreviewTailPin]（maxValue
 * 测量后驱动，不再读上一拍旧值）。
 * ④ B批拆包：主件只留三态机 + 计时效应 + Row 编排；灯泡图标拆 [ReasoningStepIcon]、
 * 动态标题三分支拆 [ReasoningStepLabel]、右侧实时耗时拆 [ReasoningStepTimingExtra]。
 */
@Composable
fun ReasoningStep(part: ChatMessagePart.Thinking) {
    val loading = part.finishedAt == null
    var state by remember { mutableStateOf(ReasoningCardState.Collapsed) }
    var durationSeconds by remember { mutableStateOf(initialSeconds(part)) }
    val scrollState = rememberScrollState()
    val previewTouch = remember { ListTouchFlag() }
    // 内层预览被用户划走（脱离尾钉）——由尾钉写、跨 effect 重启存活：自动闭合只在「没在读」时执行，
    // 且这一步结束（loading 翻转）不会把它抹平（二十一拍二次修正）
    val previewDetached = remember { mutableStateOf(false) }

    // 渲染提交脉冲（列表级下发）：思考是纯 Text 同步渲染，没有 MarkdownText 那样的 artifact 回灌处
    // 可打点——「内容变化 = 高度即将变化」的同拍脉冲由此补上。正文侧钉底三源里 ② 是唯一保证项，
    // 思考此前只有 ①（前沿占位、非保证项）和 ③（事后电平、先下垂才发现），高速大块推流时
    // 底边一帧冲下去几百 px 再被拽回，见 RenderCommitTick KDoc。
    val renderTick = LocalRenderCommitTick.current
    // 列表锚定上报通道（2026-10-29）：自动闭合那拍报收缩意图 → 列表把差额垫进末尾留白，
    // 内容总高不变 ⇒ 库不 clamp ⇒ 框顶（及上文全部历史）零位移，闭合只由框内顶锚完成
    // （卡顶钉死、底边向上收）。弹窗/Preview 下为 null ⇒ 空转零副作用。
    val listAnchor = LocalListAnchor.current
    // 本步内容区实测高（px）：自动闭合那拍交给列表当**收缩差额**——保底下限只许比气泡内容高
    // 出这么多，绝不拿「闭合前整条气泡高」去撑（否则用户手动收起整条展开链 = 底部一大片空白）。
    var contentHeightPx by remember { mutableStateOf(0f) }
    // 用户手动展开 / 内层被划走 = 读位电平（收起、回尾、外层回底或组件销毁时自动 end）；
    // 自动预览本身不算读位，避免默认态把流式跟随停掉
    rememberReadingToken(
        active = state == ReasoningCardState.Expanded || previewDetached.value,
        listAnchor = listAnchor,
    )

    // 离开 Preview（手动展开 / 收起）后，内层滚动位置不再有意义：清掉脱离态，
    // 否则 previewDetached 会一直为真、把读位 token 挂死（follow 永久停摆）。
    LaunchedEffect(state) {
        if (state != ReasoningCardState.Preview) previewDetached.value = false
    }

    // 生成中自动预览；生成完把「预览」自动收成「收起」（手动展开的 Expanded 不受影响；
    // 内层预览被用户划走时不收，等他回尾/外层回底后再收）
    LaunchedEffect(part.content, loading, previewDetached.value) {
        if (loading) {
            if (!state.expanded) {
                state = ReasoningCardState.Preview
            }
            // 与 recomposition 同帧、在测量前：电平 pending 在增长自己那次测量里 = 钉底原子落地
            renderTick.tick()
        } else if (state == ReasoningCardState.Preview && !previewDetached.value) {
            // 自动闭合（2026-10-29 用户令「顶边不允许动」）：先报收缩意图、再翻状态——
            // 顺序不可倒（与 ThinkingBlock 点开「先上报后翻转」同款）：意图须赶在收起测量之前落地，
            // 末尾垫高才能在**同一次测量**里把差额补掉；否则差额被 LazyList 夹回 = 框顶下沉 + 历史下移。
            // 附带本步自身内容高：本次闭合真正会消失的就是这么多（2026-11-04 收窄取样口径）。
            listAnchor?.collapseIntent(contentHeightPx)
            state = ReasoningCardState.Collapsed
        }
    }
    ReasoningPreviewTailPin(
        scrollState = scrollState, loading = loading,
        isPreview = { state == ReasoningCardState.Preview }, listAnchor = listAnchor,
        touchFlag = previewTouch,
        detached = previewDetached,
    )
    // 尾钉本体（随 ChatScroll 取证仪表）拆至 ReasoningPreviewTailPin.kt（守 300 硬门），同包直调
    // 生成中实时计时（50ms 一跳）
    LaunchedEffect(loading) {
        if (loading) {
            while (isActive) {
                durationSeconds = ((part.finishedAt ?: System.currentTimeMillis()) - part.createdAt).coerceAtLeast(0) / 1000f
                delay(50)
            }
        }
    }

    val contentVisible = state != ReasoningCardState.Collapsed
    val thinkingTitle = part.content.extractThinkingTitle()
    val showThinkingTitle = loading && thinkingTitle != null
    val hasTiming = part.createdAt > 0L

    // 限高/渐隐钳制闩锁：按**迁移方向**定值——Preview 钳 / Expanded 不钳 /
    // Collapsed **保持上一拍**。Preview→Collapsed（自动收起）保持钳：起收即已钳过，无跳变（甲案语义）；
    // Expanded→Collapsed（手动收起）保持**不钳**——若同帧钳上 heightIn(100.dp)，RevealBox 的被测高度
    // 瞬间全量→100dp = 「还没开始收缩、底部先消失一节 + 渐隐」（真机一帧回放实证）；收起动画必须
    // 从全量高度起收。Collapsed 静息态内容不组合，闩值无所谓；再入 Preview/Expanded 时显式定值。
    var clampPreview by remember { mutableStateOf(false) }
    when (state) {
        ReasoningCardState.Expanded -> clampPreview = false
        ReasoningCardState.Preview -> clampPreview = true
        ReasoningCardState.Collapsed -> Unit
    }

    ThinkingStepRow(
        icon = { ReasoningStepIcon() },
        label = { ReasoningStepLabel(showThinkingTitle, thinkingTitle, hasTiming, durationSeconds) },
        extra = if (showThinkingTitle && hasTiming) {
            { ReasoningStepTimingExtra(durationSeconds) }
        } else {
            null
        },
        expanded = state == ReasoningCardState.Expanded,
        onExpandedChange = { next ->
            state = if (loading) {
                if (next) ReasoningCardState.Expanded else ReasoningCardState.Preview
            } else {
                if (next) ReasoningCardState.Expanded else ReasoningCardState.Collapsed
            }
        },
        contentVisible = contentVisible,
        onContentHeight = { contentHeightPx = it },
        content = {
            Box(modifier = Modifier) {
                ReasoningContent(
                    content = part.content,
                    // 限高/尾渐变/贴底只在钳制态生效（闩锁语义见上方八拍注释：手动收起期间不钳、
                    // 自动收起〔Preview→Collapsed〕保持钳——两种迁移都无同帧高度跳变）。
                    isPreview = clampPreview,
                    scrollState = scrollState,
                    touchFlag = previewTouch,
                )
            }
        },
    )
}

/**
 * 预览区尾部钉住：本体（语义零改动）随 ChatScroll 取证仪表拆至 [ReasoningPreviewTailPin.kt]
 * （2026-11-04 守 300 硬门）——监听 maxValue、测量后驱动、loading 键长活不随 chunk 重启的
 * 全部设计理由见彼处 KDoc。
 */

/** 灯泡图标（secondary 色）。④ B批拆包自 [ReasoningStep]。 */
@Composable
private fun ReasoningStepIcon() {
    Icon(
        imageVector = AppIcons.Model_Thinking,
        contentDescription = null,
        modifier = Modifier.size(ChatPartsDimens.stepIconSize),
        tint = MaterialTheme.colorScheme.secondary,
    )
}

/** 标题三分支：生成中有加粗标题 → AnimatedContent 动态标题；有时序 → 实时秒数；否则静态「思考中」。④ B批拆包自 [ReasoningStep]。 */
@Composable
private fun ReasoningStepLabel(
    showThinkingTitle: Boolean,
    thinkingTitle: String?,
    hasTiming: Boolean,
    durationSeconds: Float,
) {
    when {
        // 补 thinkingTitle != null：原主件靠 showThinkingTitle 定义处智能转换，拆参后链条断开，此处显式恢复（语义等价）
        showThinkingTitle && thinkingTitle != null -> AnimatedContent(targetState = thinkingTitle, label = "thinkingTitle") { title ->
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        hasTiming -> Text(
            text = stringResource(R.string.chat_thinking_seconds, durationSeconds),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.secondary,
        )
        else -> Text(
            text = stringResource(R.string.chat_thinking_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
}

/** 右侧实时耗时小字（仅「动态标题 + 有时序」并存时显示）。④ B批拆包自 [ReasoningStep]。 */
@Composable
private fun ReasoningStepTimingExtra(durationSeconds: Float) {
    Text(
        text = formatDuration(durationSeconds),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.secondary,
    )
}
