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
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.ListTouchFlag
import com.mine.minechat.feature.chat.message.LocalListAnchor
import com.mine.minechat.feature.chat.message.rememberReadingToken
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.designsystem.icon.AppIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

// 思考步骤三态：收起 / 预览（生成中自动预览）/ 展开。
private enum class ReasoningCardState(val expanded: Boolean) {
    Collapsed(false), Preview(true), Expanded(true),
}

// 取思考原文里最后一条「整行加粗标题」作为动态标题，无则返回 null。
private val THINKING_TITLE_REGEX = Regex("""^\*\*(.+?)\*\*\s*$""", RegexOption.MULTILINE)
private fun String.extractThinkingTitle(): String? =
    THINKING_TITLE_REGEX.findAll(this).lastOrNull()?.groupValues?.get(1)?.trim()

private fun initialSeconds(part: ChatMessagePart.Thinking): Float {
    if (part.createdAt <= 0L) return 0f
    val end = part.finishedAt ?: System.currentTimeMillis()
    return ((end - part.createdAt) / 1000f).coerceAtLeast(0f)
}

private fun formatDuration(seconds: Float): String = String.format(Locale.US, "%.1fs", seconds)

// 单个思考步骤：灯泡图标 + 动态标题/实时耗时 + 三态预览，供消息气泡思考块使用。
@Composable
fun ReasoningStep(part: ChatMessagePart.Thinking) {
    val loading = part.finishedAt == null
    var state by remember { mutableStateOf(ReasoningCardState.Collapsed) }
    var durationSeconds by remember { mutableStateOf(initialSeconds(part)) }
    val scrollState = rememberScrollState()
    val previewTouch = remember { ListTouchFlag() }
    // 预览被用户划走的脱离标记：自动收起只在「没在读」时执行，loading 翻转不抹平它
    val previewDetached = remember { mutableStateOf(false) }

    // 列表锚定通道（弹窗/Preview 下为 null ⇒ 空转零副作用）
    val listAnchor = LocalListAnchor.current
    // 用户手动展开 / 内层被划走 = 读位电平；自动预览本身不算读位
    rememberReadingToken(
        active = state == ReasoningCardState.Expanded || previewDetached.value,
        listAnchor = listAnchor,
    )

    // 离开 Preview 后清掉脱离态，避免 previewDetached 挂死读位 token
    LaunchedEffect(state) {
        if (state != ReasoningCardState.Preview) previewDetached.value = false
    }

    // 生成中自动预览；生成完自动收成「收起」（手动展开不受影响；预览被划走时等回尾再收）
    LaunchedEffect(part.content, loading, previewDetached.value) {
        if (loading) {
            if (!state.expanded) {
                state = ReasoningCardState.Preview
            }
        } else if (state == ReasoningCardState.Preview && !previewDetached.value) {
            state = ReasoningCardState.Collapsed
        }
    }
    ReasoningPreviewTailPin(
        scrollState = scrollState, loading = loading,
        isPreview = { state == ReasoningCardState.Preview }, listAnchor = listAnchor,
        touchFlag = previewTouch,
        detached = previewDetached,
    )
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

    // 限高/渐隐钳制闩锁：按迁移方向定值——Preview 钳、Expanded 不钳、Collapsed 保持上一拍；
    // 手动收起须从全量高度起收，避免同帧高度跳变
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
        content = {
            Box(modifier = Modifier) {
                ReasoningContent(
                    content = part.content,
                    // 限高/尾渐变/贴底只在钳制态生效
                    isPreview = clampPreview,
                    scrollState = scrollState,
                    touchFlag = previewTouch,
                )
            }
        },
    )
}

// 灯泡图标（secondary 色）。
@Composable
private fun ReasoningStepIcon() {
    Icon(
        imageVector = AppIcons.Model_Thinking,
        contentDescription = null,
        modifier = Modifier.size(ChatPartsDimens.stepIconSize),
        tint = MaterialTheme.colorScheme.secondary,
    )
}

// 标题三分支：生成中有加粗标题 → 动态标题；有时序 → 实时秒数；否则静态「思考中」。
@Composable
private fun ReasoningStepLabel(
    showThinkingTitle: Boolean,
    thinkingTitle: String?,
    hasTiming: Boolean,
    durationSeconds: Float,
) {
    when {
        showThinkingTitle && thinkingTitle != null -> AnimatedContent(targetState = thinkingTitle, label = "thinkingTitle") { title ->
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.textColors.tertiary,
            )
        }
        hasTiming -> Text(
            text = stringResource(R.string.chat_thinking_seconds, durationSeconds),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.textColors.tertiary,
        )
        else -> Text(
            text = stringResource(R.string.chat_thinking_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.textColors.tertiary,
        )
    }
}

// 右侧实时耗时小字（仅「动态标题 + 有时序」并存时显示）。
@Composable
private fun ReasoningStepTimingExtra(durationSeconds: Float) {
    Text(
        text = formatDuration(durationSeconds),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.textColors.tertiary,
    )
}
