package com.mine.minechat.feature.creation.component

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.creation.CreationFeedback
import com.mine.minechat.feature.creation.CreationLibraryUiState
import com.mine.minechat.feature.creation.R

private val composerCorner = 24.dp
private val composerPaddingH = 16.dp
private val composerPaddingTop = 14.dp
private val composerPaddingBottom = 12.dp
private val sourceDotSize = 8.dp
private val sourceChevronSize = 15.dp
private val sourcePillPadH = 12.dp
private val sourcePillPadV = 6.dp
private val sourcePillGap = 8.dp
private val paramChipPadH = 10.dp
private val paramChipPadV = 5.dp
private val paramChipGap = 6.dp
private val sendButtonSize = 40.dp
private val sendIconSize = 20.dp
private val sendProgressSize = 18.dp
private val progressStroke = 2.dp

@Composable
internal fun SketchComposer(
    state: CreationLibraryUiState,
    editPrompt: (String) -> Unit,
    openSources: () -> Unit,
    generate: () -> Unit,
    extraFields: (@Composable () -> Unit)? = null,
) {
    val showPrompt = state.workflow?.parameters?.none { it.key == "prompt" && it.type == "string" } != true
    val (feedbackText, feedbackColor) = when (val fb = state.feedback) {
        CreationFeedback.Saved -> stringResource(R.string.creation_saved) to MaterialTheme.colorScheme.primary
        is CreationFeedback.Failure -> (fb.reason ?: stringResource(R.string.creation_failed)) to MaterialTheme.colorScheme.error
        null -> null to MaterialTheme.textColors.secondary
    }
    val params = buildList {
        state.selection?.let { add(stringResource(it.mode.groupLabel)) }
        state.workflow?.parameters?.takeIf { it.isNotEmpty() }?.let { add("${it.size} 项参数") }
    }
    CreationComposerCard(
        sourceText = sourceLabel(state),
        sourceReady = state.sourceName != null,
        sourceMissing = state.sourceMissing,
        onOpenSources = openSources,
        showPrompt = showPrompt,
        prompt = state.prompt,
        onPromptChange = editPrompt,
        placeholder = stringResource(R.string.creation_example),
        paramTags = params,
        feedbackText = feedbackText,
        feedbackColor = feedbackColor,
        canSubmit = state.canGenerate,
        busy = state.busy,
        submitContentDescription = stringResource(if (state.busy) R.string.creation_generating else R.string.creation_generate),
        onSubmit = generate,
        extraFields = extraFields,
    )
}

// 方案 A 创作框：顶部选择配置 → 中间输入信息（+ 动态参数） → 底部左侧参数 + 右侧圆形发送
@Composable
internal fun CreationComposerCard(
    sourceText: String,
    sourceReady: Boolean,
    sourceMissing: Boolean,
    onOpenSources: () -> Unit,
    showPrompt: Boolean,
    prompt: String,
    onPromptChange: (String) -> Unit,
    placeholder: String,
    paramTags: List<String>,
    feedbackText: String?,
    feedbackColor: Color,
    canSubmit: Boolean,
    busy: Boolean,
    submitContentDescription: String,
    onSubmit: () -> Unit,
    extraFields: (@Composable () -> Unit)? = null,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(composerCorner),
        color = creationCardColor(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize()
                .padding(
                    start = composerPaddingH,
                    end = composerPaddingH,
                    top = composerPaddingTop,
                    bottom = composerPaddingBottom,
                ),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            SourceSelectorPill(sourceText, sourceReady, sourceMissing, onOpenSources)
            if (showPrompt) {
                EditorTextField(
                    label = null,
                    value = prompt,
                    onValueChange = onPromptChange,
                    placeholder = placeholder,
                    minLines = 3,
                    maxLines = 5,
                    colors = borderlessEditorColors(),
                )
            }
            extraFields?.invoke()
            ComposerFooter(paramTags, feedbackText, feedbackColor, canSubmit, busy, submitContentDescription, onSubmit)
        }
    }
}

@Composable
private fun SourceSelectorPill(label: String, isReady: Boolean, isMissing: Boolean, onClick: () -> Unit) {
    val dotColor = when {
        isMissing -> MaterialTheme.colorScheme.error
        isReady -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    val textColor = if (isReady) MaterialTheme.textColors.primary else MaterialTheme.textColors.secondary
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = textColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = sourcePillPadH, vertical = sourcePillPadV),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(sourcePillGap),
        ) {
            Box(modifier = Modifier.size(sourceDotSize).clip(CircleShape).background(dotColor))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(AppIcons.Chevron_Right, contentDescription = null, modifier = Modifier.size(sourceChevronSize))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComposerFooter(
    paramTags: List<String>,
    feedbackText: String?,
    feedbackColor: Color,
    canSubmit: Boolean,
    busy: Boolean,
    submitContentDescription: String,
    onSubmit: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
            if (paramTags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(paramChipGap),
                    verticalArrangement = Arrangement.spacedBy(paramChipGap),
                ) {
                    paramTags.forEach { tag ->
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.textColors.secondary,
                        ) {
                            Text(
                                text = tag,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = paramChipPadH, vertical = paramChipPadV),
                            )
                        }
                    }
                }
            }
            if (!feedbackText.isNullOrBlank()) {
                Text(feedbackText, style = MaterialTheme.typography.bodySmall, color = feedbackColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        val btnBg = if (canSubmit || busy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
        val btnFg = if (canSubmit || busy) MaterialTheme.colorScheme.onPrimary else MaterialTheme.textColors.disabled
        Surface(
            onClick = onSubmit,
            enabled = canSubmit,
            shape = CircleShape,
            color = btnBg,
            contentColor = btnFg,
            modifier = Modifier.size(sendButtonSize),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(sendProgressSize), strokeWidth = progressStroke, color = btnFg)
                } else {
                    Icon(AppIcons.Chat_Send, contentDescription = submitContentDescription, modifier = Modifier.size(sendIconSize))
                }
            }
        }
    }
}

@Composable
private fun borderlessEditorColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    disabledContainerColor = Color.Transparent,
    focusedTextColor = MaterialTheme.colorScheme.onSurface,
    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
    cursorColor = MaterialTheme.colorScheme.primary,
    focusedBorderColor = Color.Transparent,
    unfocusedBorderColor = Color.Transparent,
    disabledBorderColor = Color.Transparent,
    errorBorderColor = Color.Transparent,
    focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
    unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
)

@Composable
private fun sourceLabel(state: CreationLibraryUiState): String {
    val selected = state.selection ?: return stringResource(R.string.creation_select_source)
    val name = state.sourceName ?: return stringResource(
        if (state.sourceMissing) R.string.creation_source_missing else R.string.creation_loading_source,
    )
    return stringResource(R.string.creation_source_named, stringResource(selected.mode.groupLabel), name)
}

@Preview(showBackground = true)
@Composable
private fun SketchComposerPreview() {
    MineChatTheme {
        Box(Modifier.padding(Dimens.spacingL)) {
            SketchComposer(CreationLibraryUiState(), {}, {}, {})
        }
    }
}
