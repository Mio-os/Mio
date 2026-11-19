package com.mine.minechat.feature.creation.component

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.feature.creation.CreationFeedback
import com.mine.minechat.feature.creation.CreationLibraryUiState
import com.mine.minechat.feature.creation.R

private val sourceChevronSize = 16.dp

@Composable
internal fun SketchComposer(
    state: CreationLibraryUiState,
    editPrompt: (String) -> Unit,
    openSources: () -> Unit,
    generate: () -> Unit,
) {
    Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            Modifier.fillMaxWidth().animateContentSize().padding(Dimens.spacingM),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            if (state.workflow?.parameters?.none { it.key == "prompt" && it.type == "string" } != true)
                EditorTextField(label = stringResource(R.string.creation_prompt), value = state.prompt,
                onValueChange = editPrompt, placeholder = stringResource(R.string.creation_example),
                minLines = 3, maxLines = 5)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                TextButton(onClick = openSources, modifier = Modifier.weight(1f)) {
                    Text(sourceLabel(state), Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(AppIcons.Chevron_Right, contentDescription = null, modifier = Modifier.size(sourceChevronSize))
                }
                Button(onClick = generate, enabled = state.canGenerate) {
                    Text(stringResource(if (state.busy) R.string.creation_generating else R.string.creation_generate))
                }
            }
            when (val result = state.feedback) {
                CreationFeedback.Saved -> Text(stringResource(R.string.creation_saved), style = MaterialTheme.typography.bodySmall)
                is CreationFeedback.Failure -> Text(result.reason ?: stringResource(R.string.creation_failed),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                null -> Unit
            }
        }
    }
}

@Composable
private fun sourceLabel(state: CreationLibraryUiState): String {
    val selected = state.selection ?: return stringResource(R.string.creation_select_source)
    val name = state.sourceName ?: return stringResource(
        if (state.sourceMissing) R.string.creation_source_missing else R.string.creation_loading_source)
    return stringResource(R.string.creation_source_named, stringResource(selected.mode.groupLabel), name)
}
