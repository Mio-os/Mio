package com.mine.mio.feature.creation.component

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioShapes
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.solidColor
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.creation.CreationFeedback
import com.mine.mio.feature.creation.CreationLibraryUiState
import com.mine.mio.feature.creation.R

private val composerCorner = 24.dp
private val composerPaddingH = 16.dp
private val composerPaddingTop = 14.dp
private val composerPaddingBottom = 12.dp
private val paramChipPadH = 10.dp
private val paramChipPadV = 5.dp
private val paramChipGap = 6.dp
private val sendButtonSize = Dimens.touchTargetMin
private val sendIconSize = 20.dp
private val sendProgressSize = 18.dp
private val progressStroke = 2.dp

@Composable
internal fun SketchComposer(
    state: CreationLibraryUiState,
    video: Boolean,
    onVideoChange: (Boolean) -> Unit,
    editPrompt: (String) -> Unit,
    openSources: () -> Unit,
    generate: () -> Unit,
    extraFields: (@Composable () -> Unit)? = null,
) {
    val showPrompt = state.workflow?.parameters?.none { it.key == "prompt" && it.type == "string" } != true
    val (feedbackText, feedbackColor) = when (val fb = state.feedback) {
        is CreationFeedback.Progress -> fb.label to MaterialTheme.textColors.secondary
        CreationFeedback.Saved -> stringResource(R.string.creation_saved) to MaterialTheme.textColors.success
        is CreationFeedback.Failure -> (fb.reason?.takeIf(String::isNotBlank) ?: stringResource(R.string.creation_failed)) to MaterialTheme.textColors.danger
        null -> null to MaterialTheme.textColors.secondary
    }
    val params = buildList {
        state.workflow?.parameters?.takeIf { it.isNotEmpty() }?.let { add("${it.size} 项参数") }
    }
    CreationComposerCard(
        video = video,
        onVideoChange = onVideoChange,
        sourceText = sourceLabel(state),
        sourceReady = state.sourceName != null,
        sourceMissing = state.sourceMissing,
        onOpenSources = openSources,
        showPrompt = showPrompt,
        prompt = state.prompt,
        onPromptChange = editPrompt,
        placeholder = stringResource(R.string.creation_prompt_placeholder),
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

// 创作输入卡：左上角「图片 / 视频」轻量枚举 → 中间提示词（无双层缩进，与上下 16dp 严格左对齐）
// → 左下角「生成来源」胶囊 + 动态参数摘要 → 右下角圆形发送按钮。
@Composable
internal fun CreationComposerCard(
    video: Boolean,
    onVideoChange: (Boolean) -> Unit,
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
    CreationSurfaceCard(
        shape = MaterialTheme.mioShapes.shapeFor(composerCorner),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize()
                .padding(top = composerPaddingTop, bottom = composerPaddingBottom),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            MediaKindRow(
                video = video,
                onVideoChange = onVideoChange,
                modifier = Modifier.padding(horizontal = composerPaddingH),
            )
            if (showPrompt) {
                // OutlinedTextField 自带 16dp 横向内边距，放通栏即与上下行 16dp 严格对齐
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
            if (extraFields != null) {
                Box(modifier = Modifier.fillMaxWidth().padding(horizontal = composerPaddingH)) {
                    extraFields()
                }
            }
            if (!feedbackText.isNullOrBlank()) {
                Text(
                    text = feedbackText,
                    style = MaterialTheme.typography.bodySmall,
                    color = feedbackColor,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = composerPaddingH),
                )
            }
            ComposerFooter(
                sourceText = sourceText,
                sourceReady = sourceReady,
                sourceMissing = sourceMissing,
                onOpenSources = onOpenSources,
                paramTags = paramTags,
                canSubmit = canSubmit,
                busy = busy,
                submitContentDescription = submitContentDescription,
                onSubmit = onSubmit,
                modifier = Modifier.padding(horizontal = composerPaddingH),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComposerFooter(
    sourceText: String,
    sourceReady: Boolean,
    sourceMissing: Boolean,
    onOpenSources: () -> Unit,
    paramTags: List<String>,
    canSubmit: Boolean,
    busy: Boolean,
    submitContentDescription: String,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(paramChipGap),
            verticalArrangement = Arrangement.spacedBy(paramChipGap),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            SourceSelectorPill(sourceText, sourceReady, sourceMissing, onOpenSources)
            val badgeStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Badge)
            paramTags.forEach { tag ->
                Box(
                    modifier = Modifier.surface(badgeStyle, CircleShape),
                ) {
                    Text(
                        text = tag,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.textColors.secondary,
                        modifier = Modifier.padding(horizontal = paramChipPadH, vertical = paramChipPadV),
                    )
                }
            }
        }
        val active = canSubmit || busy
        val accentDot = LocalMioStyleKit.current.controlTheme.accentIndicatorDot
        val engine = LocalSurfaceEngine.current
        if (accentDot || !active) {
            val btnFg = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.textColors.disabled
            val slot = if (active) SurfaceSlot.ControlRaised else SurfaceSlot.ControlInset
            Box(
                modifier = Modifier
                    .size(sendButtonSize)
                    .surface(engine.surface(slot), CircleShape),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .clickable(enabled = canSubmit, role = Role.Button, onClick = onSubmit)
                        .semantics { contentDescription = submitContentDescription },
                    contentAlignment = Alignment.Center,
                ) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(sendProgressSize), strokeWidth = progressStroke, color = btnFg)
                    } else {
                        Icon(AppIcons.Chat_Send, contentDescription = null, tint = btnFg, modifier = Modifier.size(sendIconSize))
                    }
                }
            }
        } else {
            val btnBg = MaterialTheme.colorScheme.primary
            val btnFg = MaterialTheme.colorScheme.onPrimary
            Surface(
                onClick = onSubmit,
                enabled = canSubmit,
                shape = CircleShape,
                color = btnBg,
                contentColor = btnFg,
                modifier = Modifier
                    .size(sendButtonSize)
                    .semantics { contentDescription = submitContentDescription },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(sendProgressSize), strokeWidth = progressStroke, color = btnFg)
                    } else {
                        Icon(AppIcons.Chat_Send, contentDescription = null, modifier = Modifier.size(sendIconSize))
                    }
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
    focusedPlaceholderColor = MaterialTheme.textColors.secondary,
    unfocusedPlaceholderColor = MaterialTheme.textColors.secondary,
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
    MioTheme {
        Box(Modifier.padding(Dimens.spacingL)) {
            SketchComposer(CreationLibraryUiState(), video = false, onVideoChange = {}, {}, {}, {})
        }
    }
}
