package com.mine.minechat.feature.chat.message.parts

import android.util.Log
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.feature.chat.R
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
 * 2026-09-26 ④ B批拆包：主件只留三态机 + 计时效应 + Row 编排；灯泡图标拆 [ReasoningStepIcon]、
 * 动态标题三分支拆 [ReasoningStepLabel]、右侧实时耗时拆 [ReasoningStepTimingExtra]。
 */
@Composable
fun ReasoningStep(part: ChatMessagePart.Thinking) {
    val loading = part.finishedAt == null
    var state by remember { mutableStateOf(ReasoningCardState.Collapsed) }
    var durationSeconds by remember { mutableStateOf(initialSeconds(part)) }
    val scrollState = rememberScrollState()

    // 生成中自动预览 + 预览区钉住尾部；生成完把「预览」自动收成「收起」（手动展开的 Expanded 不受影响）
    LaunchedEffect(part.content, loading) {
        if (loading) {
            if (!state.expanded) {
                state = ReasoningCardState.Preview
                Log.d(TAG, "Thinking→Preview contentLen=${part.content.length}")
            }
            scrollState.scrollTo(scrollState.maxValue)
        } else if (state == ReasoningCardState.Preview) {
            state = ReasoningCardState.Collapsed
            Log.d(TAG, "Thinking Preview→Collapsed contentLen=${part.content.length}")
        }
    }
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
        content = {
            Box(modifier = Modifier) {
                ReasoningContent(
                    content = part.content,
                    // 限高/尾渐变/贴底只在「**没有**手动展开」时生效（= 预览态语义）。收起动画期间必须继续限高：
                    // 若绑成 `state == Preview`，则 Preview→Collapsed 的**同一帧**就解除了 heightIn(max=100.dp)，
                    // exit 动画改从**全量正文**的高度起跑 ⇒ 屏上「先全量展开、再收缩」（2026-10-09 实测）。
                    // 全量只属于手动 Expanded：手动展开后的收缩自然从全量高度整体缩掉（两向对称，同 ThinkingStepRow 甲案）。
                    isPreview = state != ReasoningCardState.Expanded,
                    scrollState = scrollState,
                )
            }
        },
    )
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
            text = content,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}