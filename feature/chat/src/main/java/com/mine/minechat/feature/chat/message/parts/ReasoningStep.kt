package com.mine.minechat.feature.chat.message.parts

import com.mine.minechat.core.model.log.MineLog
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.FrameGeometryProbe
import com.mine.minechat.feature.chat.message.LocalRenderCommitTick
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.designsystem.icon.AppIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

// 贴底跟随日志 tag（与 MessageList 共用，诊断思考/正文不滚动；抓 logcat 过滤 ChatScroll）
private const val TAG = "ChatScroll"

/** 思考步骤三态：收起 / 预览（生成中自动预览、底部渐变淡出）/ 展开（对齐 MR ReasoningCardState）。 */
private enum class ReasoningCardState(val expanded: Boolean) {
    Collapsed(false), Preview(true), Expanded(true),
}

/** 取思考原文里「整行加粗标题」（最后一条）作为动态标题，无则返回 null（对齐 MR extractThinkingTitle）。 */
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
 * 单个思考步骤（对齐 MR ChatMessageReasoningStep）：灯泡图标 + 动态标题 / 实时耗时 + 三态预览。
 * 生成中自动进入「预览」并实时计时、内容尾部渐变淡出、限高 100dp；生成完自动收起（手动展开则不收回）。
 * 高速推流防护（2026-10-10）：内容变化同拍打 [RenderCommitTick]（思考无 artifact 回灌处，脉冲由此补，
 * 列表钉底电平才能 pending 在增长自己那次测量里）；预览尾部钉住改 [ReasoningPreviewTailPin]（maxValue
 * 测量后驱动，不再读上一拍旧值）。
 * 2026-09-26 ④ B批拆包：主件只留三态机 + 计时效应 + Row 编排；灯泡图标拆 [ReasoningStepIcon]、
 * 动态标题三分支拆 [ReasoningStepLabel]、右侧实时耗时拆 [ReasoningStepTimingExtra]。
 */
@Composable
fun ReasoningStep(part: ChatMessagePart.Thinking) {
    val loading = part.finishedAt == null
    var state by remember { mutableStateOf(ReasoningCardState.Collapsed) }
    var durationSeconds by remember { mutableStateOf(initialSeconds(part)) }
    val scrollState = rememberScrollState()

    // 渲染提交脉冲（列表级下发）：思考是纯 Text 同步渲染，没有 MarkdownText 那样的 artifact 回灌处
    // 可打点——「内容变化 = 高度即将变化」的同拍脉冲由此补上。正文侧钉底三源里 ② 是唯一保证项，
    // 思考此前只有 ①（前沿占位、非保证项）和 ③（事后电平、先下垂才发现），高速大块推流时
    // 底边一帧冲下去几百 px 再被拽回（2026-10-10 实测症状），见 RenderCommitTick KDoc。
    val renderTick = LocalRenderCommitTick.current

    // 生成中自动预览；生成完把「预览」自动收成「收起」（手动展开的 Expanded 不受影响）
    LaunchedEffect(part.content, loading) {
        if (loading) {
            if (!state.expanded) {
                state = ReasoningCardState.Preview
                MineLog.w(TAG, "Thinking→Preview contentLen=${part.content.length}") // TODO(debug) 复现诊断，w 级过 R8
                // TODO(debug) 时序取证（结案后删）：思考首个 delta —— 与「发送」「思考结束」拉开时间轴
                ThinkingTimeline.thinkingFirstChunk(part.content.length)
                // TODO(debug) 几何取证（结案后删）：②= 思考窗「后 24 帧」倒计时起点（卡片首次组合）
                FrameGeometryProbe.noteThinkingFirstChunk()
            }
            // 与 recomposition 同帧、在测量前：电平 pending 在增长自己那次测量里 = 钉底原子落地
            renderTick.tick()
        } else if (state == ReasoningCardState.Preview) {
            state = ReasoningCardState.Collapsed
            MineLog.w(TAG, "Thinking Preview→Collapsed contentLen=${part.content.length}") // TODO(debug) 复现诊断，w 级过 R8
            // TODO(debug) 时序取证（结案后删）：思考结束 = 正文即将出现的判别关键点
            ThinkingTimeline.thinkingCollapsed(part.content.length)
        }
    }
    ReasoningPreviewTailPin(scrollState = scrollState, loading = loading, isPreview = { state == ReasoningCardState.Preview })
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

    // 限高/渐隐钳制闩锁（2026-10-18 八拍）：按**迁移方向**定值——Preview 钳 / Expanded 不钳 /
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
            MineLog.w(TAG, "思考手动开关: ${if (next) "展开" else "收起"} loading=$loading contentLen=${part.content.length}") // TODO(debug) 复现诊断
            // TODO(debug) 复现取证（结案后删）：记录展开前文本真实尾部（判定「多两行」是否来自数据）
            ThinkingProbe.contentTail("手动${if (next) "展开" else "收起"}前 len=${part.content.length}", part.content)
            state = if (loading) {
                if (next) ReasoningCardState.Expanded else ReasoningCardState.Preview
            } else {
                if (next) ReasoningCardState.Expanded else ReasoningCardState.Collapsed
            }
        },
        contentVisible = contentVisible,
        content = {
            Box(modifier = Modifier) {
                ReasoningContent(
                    content = part.content,
                    // 限高/尾渐变/贴底只在钳制态生效（闩锁语义见上方八拍注释：手动收起期间不钳、
                    // 自动收起〔Preview→Collapsed〕保持钳——两种迁移都无同帧高度跳变）。
                    isPreview = clampPreview,
                    scrollState = scrollState,
                )
            }
        },
    )
}

/**
 * 预览区尾部钉住（2026-10-10 乙修）：监听 [ScrollState.maxValue]——**测量落地后**才刷新的值，
 * 增长多少钉多少。旧写法在 content 键效应里 `scrollTo(maxValue)`：效应先于本帧测量执行，读到的
 * 永远是上一拍旧值 ⇒ 预览落后内容一拍，高速大 chunk 时窗口内文字整块翻跳。
 * 不能改成「content 键效应里先等一帧再滚」的等待型写法：持续推流下每个 delta 都重启效应，
 * 挂起的等待会被逐个取消，钉住永远落不了地。本效应按 loading 键长活、不随 chunk 重启；
 * loading 结束或手动展开时不钉（尾部钉住是预览态语义）。
 */
@Composable
private fun ReasoningPreviewTailPin(
    scrollState: ScrollState,
    loading: Boolean,
    isPreview: () -> Boolean,
) {
    LaunchedEffect(loading) {
        snapshotFlow { scrollState.maxValue }
            .collect { if (loading && isPreview()) scrollState.scrollTo(it) }
    }
}

/** 灯泡图标（secondary 色）。2026-09-26 ④ B批拆包自 [ReasoningStep]。 */
@Composable
private fun ReasoningStepIcon() {
    Icon(
        imageVector = AppIcons.Model_Thinking,
        contentDescription = null,
        modifier = Modifier.size(ChatPartsDimens.stepIconSize),
        tint = MaterialTheme.colorScheme.secondary,
    )
}

/** 标题三分支：生成中有加粗标题 → AnimatedContent 动态标题；有时序 → 实时秒数；否则静态「思考中」。2026-09-26 ④ B批拆包自 [ReasoningStep]。 */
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

/** 右侧实时耗时小字（仅「动态标题 + 有时序」并存时显示）。2026-09-26 ④ B批拆包自 [ReasoningStep]。 */
@Composable
private fun ReasoningStepTimingExtra(durationSeconds: Float) {
    Text(
        text = formatDuration(durationSeconds),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.secondary,
    )
}

/** 思考正文：预览态底部渐变淡出 + 限高 100dp + 可滚动（对齐 MR ReasoningContent，正文仍纯文本直出）。 */
@Composable
private fun ReasoningContent(
    content: String,
    isPreview: Boolean,
    scrollState: androidx.compose.foundation.ScrollState,
    fadeHeight: Float = 64f,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 增长平滑（2026-10-11 闪面根治）：展开态流式每 delta 高度硬台阶 +1 行 ⇒ 钉底逐行硬跳 =
            // 「下面一直闪」；弹簧抹平后与正文观感一致。显隐动画仍归 ThinkingStepRow 的
            // AnimatedVisibility（裁剪驱动）管——本层只接管稳态增长，不回到甲案前「整卡动画 + 裸 if」。
            //
            // ⚠ 位置不可外移（2026-10-13 实测回退）：本列在思考卡圆角 Surface 的**内侧**，动画在此时
            // Surface 按**动画中的高度**测量、圆角贴着底边走；一旦上提到卡外或「思考+正文」共同父容器，
            // Surface 仍按**终值**测量，底边圆角落在父高度之外被裁掉 ⇒ 屏上反复「直角切口 ↔ 圆角」。
            .animateContentSize()
            .let { contentModifier ->
                if (isPreview) {
                    contentModifier
                        .graphicsLayer { alpha = 0.99f }
                        .drawWithCache {
                            val brush = Brush.verticalGradient(
                                startY = 0f,
                                endY = size.height,
                                colorStops = arrayOf(
                                    0.0f to Color.Transparent,
                                    (fadeHeight / size.height) to Color.Black,
                                    (1f - fadeHeight / size.height) to Color.Black,
                                    1.0f to Color.Transparent,
                                ),
                            )
                            onDrawWithContent {
                                drawContent()
                                drawRect(brush = brush, size = size, blendMode = BlendMode.DstIn)
                            }
                        }
                        .heightIn(max = 100.dp)
                        .verticalScroll(scrollState)
                } else {
                    contentModifier
                }
            },
    ) {
        Text(
            // #40 HTML 空白语义（2026-10-16）：结构性尾空白=排版噪音，渲染侧收 trimEnd（回补 2026-10-13
            // #17 的「Gemini 尾部 \n\n 展开多两空行」治理，#39 原样纪元曾拆）。库里 content 原样不动（回传/导出保真）。
            text = content.trimEnd(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}