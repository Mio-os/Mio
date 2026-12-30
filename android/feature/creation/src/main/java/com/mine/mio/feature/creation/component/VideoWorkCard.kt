package com.mine.mio.feature.creation.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.R as DesignR
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.generation.VideoGenerationService
import com.mine.mio.core.domain.generation.VideoTask
import com.mine.mio.core.mediaview.MediaVideoPreview
import com.mine.mio.core.mediaview.VideoThumbnail
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.creation.R
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot

private const val defaultVideoAspect = 16f / 9f

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun VideoWorkCard(task: VideoTask, service: VideoGenerationService) {
    // 异步获取视频文件：远端节点首次访问需流式拉取 MP4 落盘，绝不在主线程组合期同步阻塞网络。
    var file by remember(task.id, task.phase) { mutableStateOf<File?>(null) }
    var resolved by remember(task.id, task.phase) { mutableStateOf(false) }
    LaunchedEffect(task.id, task.phase) {
        file = runSuspendCatching { withContext(Dispatchers.IO) { service.file(task) } }
            .onFailure { e -> MineLog.w("VideoWorkCard", "加载视频文件失败: ${task.id}", e) }
            .getOrNull()
        resolved = true
    }
    var play by rememberSaveable(task.id) { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable(task.id) { mutableStateOf(false) }
    var deleteError by remember(task.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val aspect = remember(task.width, task.height) {
        resolveCreationAspect(task.width, task.height, defaultVideoAspect)
    }
    val durationText = remember(task.durationMs) {
        val sec = (task.durationMs / 1000L).coerceAtLeast(1L)
        if (task.durationMs > 0L) "${sec}s" else "视频"
    }
    val shape = MaterialTheme.mioShapes.shapeFor(creationWorkCardCorner)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape)
            .clip(shape),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect)
                .combinedClickable(
                    onClick = { if (file != null) play = true },
                    onLongClick = { showMenu = true },
                ),
            contentAlignment = Alignment.Center,
        ) {
            val currentFile = file
            if (currentFile != null) {
                VideoThumbnail(file = currentFile, modifier = Modifier.fillMaxSize())
            } else if (resolved) {
                Text(
                    text = stringResource(R.string.creation_thumbnail_unavailable),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                )
            }
            WorkOverlay(
                sourceBadge = task.profileName,
                prompt = deleteError ?: task.prompt,
                trailingBadge = durationText,
            )
        }
    }

    val previewFile = file
    if (play && previewFile != null) MediaVideoPreview(previewFile) { play = false }
    if (showMenu) {
        EntityActionSheet(
            title = task.prompt.ifBlank { task.profileName },
            actions = listOf(
                SheetAction(
                    icon = LocalMioIconPack.current.resolve(MioIconKey.Delete),
                    label = stringResource(DesignR.string.common_delete),
                    destructive = true,
                    onClick = { showMenu = false; confirmDelete = true },
                ),
            ),
            onDismiss = { showMenu = false },
        )
    }
    if (confirmDelete) {
        ConfirmDeleteDialog(
            title = "删除视频作品？",
            message = "删除后本地视频文件无法恢复。",
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                deleteError = null
                scope.launch {
                    runSuspendCatching { service.removeWork(task.id) }
                        .onFailure { e ->
                            MineLog.w("VideoWorkCard", "删除视频作品失败: ${task.id}", e)
                            deleteError = e.message?.takeIf(String::isNotBlank) ?: "删除失败"
                        }
                }
            },
        )
    }
}
