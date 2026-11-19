package com.mine.minechat.feature.creation.component

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.creation.CreationFeedback
import com.mine.minechat.feature.creation.CreationLibraryUiState
import com.mine.minechat.feature.creation.R

private val composerPaddingH = 14.dp
private val composerPaddingV = 12.dp
private val sourceDotSize = 7.dp
private val sourceChevronSize = 15.dp
private val sourcePillPadH = 12.dp
private val sourcePillPadV = 6.dp
private val sourcePillGap = 6.dp
private val generateProgressSize = 14.dp
private val generateBtnPadH = 16.dp
private val generateBtnPadV = 8.dp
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
    val (hintText, hintColor) = when (val fb = state.feedback) {
        CreationFeedback.Saved -> stringResource(R.string.creation_saved) to MaterialTheme.colorScheme.primary
        is CreationFeedback.Failure -> (fb.reason ?: stringResource(R.string.creation_failed)) to MaterialTheme.colorScheme.error
        null -> stringResource(R.string.creation_composer_hint) to MaterialTheme.textColors.secondary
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
        hintText = hintText,
        hintColor = hintColor,
        canSubmit = state.canGenerate,
        busy = state.busy,
        submitLabel = stringResource(if (state.busy) R.string.creation_generating else R.string.creation_generate),
        onSubmit = generate,
        extraFields = extraFields,
    )
}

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
    hintText: String,
    hintColor: Color,
    canSubmit: Boolean,
    busy: Boolean,
    submitLabel: String,
    onSubmit: () -> Unit,
    extraFields: (@Composable () -> Unit)? = null,
) {
    val cardShape = RoundedCornerShape(Dimens.cardGroupCorner)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .surface(solidStyle(SchemeColorSlot.SurfaceBright), cardShape),
        shape = cardShape,
        color = Color.Transparent,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize()
                .padding(horizontal = composerPaddingH, vertical = composerPaddingV),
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
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            ComposerFooter(hintText, hintColor, canSubmit, busy, submitLabel, onSubmit)
        }
    }
}

@Composable
private fun SourceSelectorPill(
    label: String,
    isReady: Boolean,
    isMissing: Boolean,
    onClick: () -> Unit,
) {
    val dotColor = when {
        isMissing -> MaterialTheme.colorScheme.error
        isReady -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    val textColor = if (isReady) MaterialTheme.textColors.primary else MaterialTheme.textColors.secondary
    Surface(
        onClick = onClick,
        modifier = Modifier.surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), CircleShape),
        shape = CircleShape,
        color = Color.Transparent,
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

@Composable
private fun ComposerFooter(
    hintText: String,
    hintColor: Color,
    canSubmit: Boolean,
    busy: Boolean,
    submitLabel: String,
    onSubmit: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        Text(
            text = hintText,
            style = MaterialTheme.typography.bodySmall,
            color = hintColor,
            modifier = Modifier.weight(1f),
        )
        Button(
            onClick = onSubmit,
            enabled = canSubmit,
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = generateBtnPadH, vertical = generateBtnPadV),
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(generateProgressSize),
                    strokeWidth = progressStroke,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(Dimens.spacingXs))
            }
            Text(
                text = submitLabel,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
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
    focusedPlaceholderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f),
    unfocusedPlaceholderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f),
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
