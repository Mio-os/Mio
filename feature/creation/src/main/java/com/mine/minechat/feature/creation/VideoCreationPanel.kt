package com.mine.minechat.feature.creation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.comfyeditor.ComfyArguments
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.component.providerBrandIconSpec
import com.mine.minechat.core.designsystem.component.resolveProviderIconName
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.domain.generation.VideoGenerationService
import com.mine.minechat.core.domain.generation.VideoPhase
import com.mine.minechat.core.domain.generation.VideoTask
import com.mine.minechat.core.model.generation.VideoProfile
import com.mine.minechat.core.model.generation.VideoProtocol
import com.mine.minechat.feature.creation.component.CreationComposerCard
import com.mine.minechat.feature.creation.component.CreationSurfaceCard
import kotlinx.coroutines.launch

private val taskSpinnerSize = 18.dp
private val taskSpinnerStroke = 2.dp
private val taskTextGap = 2.dp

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
    val error by vm.error.collectAsStateWithLifecycle()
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
    val feedbackText = error.takeIf { it.isNotBlank() }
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
        feedbackColor = MaterialTheme.textColors.danger,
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
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        LazyColumn(
            contentPadding = PaddingValues(
                start = Dimens.pageSideInset,
                end = Dimens.pageSideInset,
                top = Dimens.spacingS,
                bottom = Dimens.spacingXl,
            ),
        ) {
            item { Text(stringResource(R.string.creation_select_video_source), style = MaterialTheme.typography.titleMedium) }
            if (profiles.isEmpty()) {
                item {
                    EmptyStateHint(
                        text = stringResource(R.string.creation_empty_source),
                        modifier = Modifier.padding(vertical = Dimens.spacingXl),
                    )
                }
            } else {
                items(profiles, key = { it.id }) { profile ->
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

@Composable
internal fun VideoTaskCard(task: VideoTask, service: VideoGenerationService) {
    var stop by rememberSaveable(task.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val inProgress = task.phase in setOf(VideoPhase.PENDING, VideoPhase.SUBMITTING, VideoPhase.QUEUED, VideoPhase.RUNNING, VideoPhase.DOWNLOADING)
    val terminalFailed = task.phase in setOf(VideoPhase.FAILED, VideoPhase.CANCELLED, VideoPhase.EXPIRED)
    val shape = RoundedCornerShape(Dimens.cardGroupCorner)
    CreationSurfaceCard(
        shape = shape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(Dimens.spacingM),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            if (inProgress) {
                CircularProgressIndicator(modifier = Modifier.size(taskSpinnerSize), strokeWidth = taskSpinnerStroke)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(taskTextGap)) {
                Text(
                    text = task.prompt.ifBlank { task.profileName },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.textColors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = listOf("${task.profileName} · ${task.phase.label}", task.detail)
                    .filter { it.isNotBlank() }.joinToString(" · ")
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (task.phase == VideoPhase.FAILED) MaterialTheme.textColors.danger else MaterialTheme.textColors.secondary,
                )
            }
            if (task.phase == VideoPhase.PAUSED) {
                TextButton(onClick = { scope.launch { service.resume(task.id) } }) { Text("继续") }
            }
            if (inProgress) {
                TextButton(onClick = { stop = true }) { Text("停止") }
            } else if (terminalFailed) {
                TextButton(onClick = { scope.launch { service.removeWork(task.id) } }) { Text("移除") }
            }
        }
    }
    if (stop) {
        AlertDialog(
            onDismissRequest = { stop = false },
            title = { Text("停止本地跟踪？") },
            text = { Text("服务商可能继续执行已提交的任务并计费。") },
            confirmButton = {
                TextButton(onClick = { stop = false; scope.launch { service.stopTracking(task.id) } }) { Text("停止跟踪") }
            },
            dismissButton = { TextButton(onClick = { stop = false }) { Text("取消") } },
        )
    }
}
