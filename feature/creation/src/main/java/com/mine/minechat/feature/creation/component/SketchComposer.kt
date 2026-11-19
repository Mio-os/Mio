package com.mine.minechat.feature.creation.component

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.feature.creation.CreationFeedback
import com.mine.minechat.feature.creation.CreationLibraryUiState
import com.mine.minechat.feature.creation.R

private val composerCorner = 22.dp
private val composerPaddingH = 14.dp
private val composerPaddingV = 12.dp
private val sourceDotSize = 7.dp
private val sourceChevronSize = 15.dp
private val sourcePillPadH = 11.dp
private val sourcePillPadV = 6.dp
private val sourcePillGap = 6.dp
private val generateProgressSize = 14.dp
private val generateBtnPadH = 16.dp
private val generateBtnPadV = 8.dp

@Composable
internal fun SketchComposer(
    state: CreationLibraryUiState,
    editPrompt: (String) -> Unit,
    openSources: () -> Unit,
    generate: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(composerCorner),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize()
                .padding(horizontal = composerPaddingH, vertical = composerPaddingV),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            SourceSelectorPill(state = state, onClick = openSources)
            if (state.workflow?.parameters?.none { it.key == "prompt" && it.type == "string" } != true) {
                EditorTextField(
                    label = null,
                    value = state.prompt,
                    onValueChange = editPrompt,
                    placeholder = stringResource(R.string.creation_example),
                    minLines = 3,
                    maxLines = 5,
                    colors = borderlessEditorColors(),
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            ComposerFooter(state = state, generate = generate)
        }
    }
}

@Composable
private fun SourceSelectorPill(state: CreationLibraryUiState, onClick: () -> Unit) {
    val isReady = state.sourceName != null
    val container = if (isReady) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val content = if (isReady) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    val dotColor = if (state.sourceMissing) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = container,
        contentColor = content,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = sourcePillPadH, vertical = sourcePillPadV),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(sourcePillGap),
        ) {
            Box(modifier = Modifier.size(sourceDotSize).clip(CircleShape).background(dotColor))
            Text(
                text = sourceLabel(state),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(AppIcons.Chevron_Right, contentDescription = null, modifier = Modifier.size(sourceChevronSize))
        }
    }
}

@Composable
private fun ComposerFooter(state: CreationLibraryUiState, generate: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        ComposerFeedbackText(feedback = state.feedback, modifier = Modifier.weight(1f))
        Button(
            onClick = generate,
            enabled = state.canGenerate,
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = generateBtnPadH, vertical = generateBtnPadV),
        ) {
            if (state.busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(generateProgressSize),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(Dimens.spacingXs))
            }
            Text(
                text = stringResource(if (state.busy) R.string.creation_generating else R.string.creation_generate),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun ComposerFeedbackText(feedback: CreationFeedback?, modifier: Modifier = Modifier) {
    val (text, color) = when (feedback) {
        CreationFeedback.Saved -> stringResource(R.string.creation_saved) to MaterialTheme.colorScheme.primary
        is CreationFeedback.Failure -> (feedback.reason ?: stringResource(R.string.creation_failed)) to MaterialTheme.colorScheme.error
        null -> stringResource(R.string.creation_composer_hint) to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = color, modifier = modifier)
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
