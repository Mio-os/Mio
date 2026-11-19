package com.mine.minechat.feature.creation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.generation.*
import com.mine.minechat.core.mediaview.*
import kotlinx.coroutines.launch

@Composable
internal fun VideoComposer(vm: VideoCreationModel) {
    val prompt by vm.prompt.collectAsStateWithLifecycle()
    val source by vm.source.collectAsStateWithLifecycle()
    val profiles by vm.sources.collectAsStateWithLifecycle(emptyList())
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf(false) }
    val selected = profiles.find { it.id == source }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        if (selected?.workflow?.parameters?.none { it.key == "prompt" && it.type == "string" } != true)
            OutlinedTextField(prompt, vm::edit, Modifier.fillMaxWidth(), minLines = 3,
            placeholder = { Text("描述视频画面与镜头运动") })
        selected?.workflow?.let { graph ->
            val fields by vm.fields.collectAsStateWithLifecycle()
            com.mine.minechat.core.comfyeditor.ComfyArguments(graph,fields,vm::editField)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { choosing = true }) { Text(selected?.name ?: "选择视频来源") }
            Spacer(Modifier.weight(1f))
            Button(enabled = selected != null && (prompt.isNotBlank() || selected.workflow != null) && !busy, onClick = vm::submit) { Text("生成视频") }
        }
        if (error.isNotEmpty()) Text(error)
    }
    if (choosing) ModalBottomSheet(onDismissRequest = { choosing = false }) {
        LazyColumn(contentPadding = PaddingValues(Dimens.spacingL)) {
            if (profiles.isEmpty()) item { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Text("暂无") } }
            items(profiles, key = { it.id }) { profile ->
                EntityOptionRow(name = profile.name, subtitle = profile.wireId, selected = profile.id == source,
                    onClick = { vm.select(profile.id); choosing = false })
            }
        }
    }
}

@Composable
internal fun VideoCreationItem(task: VideoTask, service: VideoGenerationService) {
    val file = remember(task) { service.file(task) }
    var play by rememberSaveable(task.id) { mutableStateOf(false) }
    var confirm by rememberSaveable(task.id) { mutableStateOf(false) }
    var stop by rememberSaveable(task.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Card {
        Column(Modifier.padding(Dimens.spacingM)) {
            if (file != null) VideoThumbnail(file, Modifier.fillMaxWidth().aspectRatio(16f / 9))
            Text(task.prompt, maxLines = 2, style = MaterialTheme.typography.titleMedium)
            Text(task.profileName + " · " + task.phase.label, style = MaterialTheme.typography.bodySmall)
            if (task.detail.isNotBlank()) Text(task.detail, style = MaterialTheme.typography.bodySmall)
            if (file != null) {
                TextButton(onClick = { play = true }) { Text("播放 · ${task.durationMs / 1000} 秒") }
                TextButton(onClick = { confirm = true }) { Text("删除作品") }
            }
            if (task.phase in setOf(VideoPhase.PENDING, VideoPhase.QUEUED, VideoPhase.RUNNING, VideoPhase.DOWNLOADING))
                TextButton(onClick = { stop = true }) { Text("停止跟踪") }
            if (task.phase == VideoPhase.PAUSED) TextButton(onClick = { scope.launch { service.resume(task.id) } }) { Text("继续") }
        }
    }
    if (play && file != null) MediaVideoPreview(file) { play = false }
    if (stop) AlertDialog(onDismissRequest = { stop = false }, title = { Text("停止本地跟踪？") },
        text = { Text("服务商可能继续执行已提交的任务并计费。") },
        confirmButton = { TextButton(onClick = { stop = false; scope.launch { service.stopTracking(task.id) } }) { Text("停止跟踪") } },
        dismissButton = { TextButton(onClick = { stop = false }) { Text("取消") } })
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("删除视频作品？") },
        confirmButton = { TextButton(onClick = { confirm = false; scope.launch { service.removeWork(task.id) } }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
}
