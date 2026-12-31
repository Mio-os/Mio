package com.mine.mio.feature.creation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.comfyeditor.ComfyArguments
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityOptionRow
import com.mine.mio.core.designsystem.component.providerBrandIconSpec
import com.mine.mio.core.designsystem.component.resolveProviderIconName
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.generation.VideoProfile
import com.mine.mio.core.model.generation.VideoProtocol
import com.mine.mio.feature.creation.component.CreationComposerCard
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
internal fun VideoComposer(
    vm: VideoCreationModel,
    video: Boolean,
    onVideoChange: (Boolean) -> Unit,
) {
    val prompt by vm.prompt.collectAsStateWithLifecycle()
    val source by vm.source.collectAsStateWithLifecycle()
    val profiles by vm.sources.collectAsStateWithLifecycle(emptyList())
    val busy by vm.busy.collectAsStateWithLifecycle()
    val feedback by vm.feedback.collectAsStateWithLifecycle()
    val fields by vm.fields.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf(false) }

    val selected = profiles.find { it.id == source }
    val sourceMissing = source.isNotBlank() && selected == null
    val sourceLabel = when {
        selected != null -> stringResource(
            R.string.creation_source_named,
            stringResource(R.string.creation_source_videos),
            selected.name,
        )
        sourceMissing -> stringResource(R.string.creation_source_missing)
        else -> stringResource(R.string.creation_select_video_source)
    }
    val showPrompt = selected?.workflow?.parameters?.none { it.key == "prompt" && it.type == "string" } != true
    val (feedbackText, feedbackColor) = when (val fb = feedback) {
        is CreationFeedback.Progress -> fb.label to MaterialTheme.textColors.secondary
        CreationFeedback.Saved -> stringResource(R.string.creation_saved) to MaterialTheme.textColors.success
        is CreationFeedback.Failure -> (fb.reason?.takeIf(String::isNotBlank) ?: stringResource(R.string.creation_failed)) to MaterialTheme.textColors.danger
        null -> null to MaterialTheme.textColors.secondary
    }
    val paramTags = buildList {
        if (selected != null) {
            if (selected.protocol == VideoProtocol.COMFYUI) {
                add("ComfyUI")
                selected.workflow?.parameters?.takeIf { it.isNotEmpty() }?.let { add("${it.size} 项参数") }
            } else {
                selected.aspectRatio.takeIf { it.isNotBlank() }?.let(::add)
                selected.duration?.let { add("${it} 秒") }
                selected.resolution?.takeIf { it.isNotBlank() }?.let(::add)
            }
        }
    }

    CreationComposerCard(
        video = video,
        onVideoChange = onVideoChange,
        sourceText = sourceLabel,
        sourceReady = selected != null,
        sourceMissing = sourceMissing,
        onOpenSources = { choosing = true },
        showPrompt = showPrompt,
        prompt = prompt,
        onPromptChange = vm::edit,
        placeholder = stringResource(R.string.creation_prompt_placeholder),
        paramTags = paramTags,
        feedbackText = feedbackText,
        feedbackColor = feedbackColor,
        canSubmit = selected != null && (prompt.isNotBlank() || selected.workflow != null) && !busy,
        busy = busy,
        submitContentDescription = stringResource(if (busy) R.string.creation_generating else R.string.creation_generate_video),
        onSubmit = vm::submit,
        extraFields = selected?.workflow?.let { graph ->
            { ComfyArguments(graph, fields, vm::editField) }
        },
    )

    if (choosing) {
        VideoSourceSheet(
            profiles = profiles,
            selectedId = source,
            onSelect = { vm.select(it); choosing = false },
            onDismiss = { choosing = false },
        )
    }
}

@Composable
private fun VideoSourceSheet(
    profiles: List<VideoProfile>,
    selectedId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    MioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        LazyColumn(
            contentPadding = PaddingValues(
                start = MaterialTheme.mioBaselines.pageSideInset,
                end = MaterialTheme.mioBaselines.pageSideInset,
                top = MaterialTheme.mioSpacing.s,
                bottom = MaterialTheme.mioSpacing.xxl,
            ),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        ) {
            item(key = "title", contentType = "title") { Text(stringResource(R.string.creation_select_video_source), style = MaterialTheme.typography.titleMedium) }
            if (profiles.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    EmptyStateHint(
                        text = stringResource(R.string.creation_empty_source),
                        modifier = Modifier.padding(vertical = MaterialTheme.mioSpacing.xxl),
                    )
                }
            } else {
                items(profiles, key = { it.id }, contentType = { "profile" }) { profile ->
                    val fallbackIcon = when (profile.protocol) {
                        VideoProtocol.SEEDANCE -> "doubao"
                        VideoProtocol.HAPPYHORSE -> "alibabacloud"
                        VideoProtocol.COMFYUI -> "comfyui"
                    }
                    val subtitle = if (profile.protocol == VideoProtocol.COMFYUI) {
                        "ComfyUI"
                    } else {
                        listOf(profile.wireId.ifBlank { "未选择模型" }, profile.aspectRatio).joinToString(" · ")
                    }
                    EntityOptionRow(
                        name = profile.name,
                        subtitle = subtitle,
                        icon = providerBrandIconSpec(resolveProviderIconName(profile.name, fallbackIcon)),
                        selected = profile.id == selectedId,
                        onClick = { onSelect(profile.id) },
                    )
                }
            }
        }
    }
}
