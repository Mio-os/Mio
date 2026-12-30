package com.mine.mio.feature.chat.message.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.contentui.rememberStablePrepared
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.generation.VideoPhase
import com.mine.mio.core.domain.generation.videoReceiptId
import com.mine.mio.core.mediaview.MediaVideoPreview
import com.mine.mio.core.model.log.MineLog
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

internal fun videoTaskStatusText(phaseLabel: String, detail: String): String =
    listOf("视频", phaseLabel, detail).filter(String::isNotBlank).joinToString(" · ")

@Composable
internal fun VideoTaskCard(receipt: String) {
    val id = remember(receipt) { videoReceiptId(receipt) } ?: return
    val service = koinInject<MioApi>().media.videoGeneration
    val row by remember(service, id) { service.observe(id) }.collectAsStateWithLifecycle(null)
    val task = row ?: return
    val scope = rememberCoroutineScope()
    var playing by remember(id) { mutableStateOf(false) }
    var resumeError by remember(id, task.phase) { mutableStateOf<String?>(null) }
    val playableFile = rememberStablePrepared<File>(
        ownerKey = task.id,
        service,
        task.phase,
        task.updated,
        dispatcher = Dispatchers.IO,
        prepare = { service.file(task) },
    )
    VideoTaskContent(
        status = videoTaskStatusText(task.phase.label, task.detail),
        paused = task.phase == VideoPhase.PAUSED,
        resumeError = resumeError,
        playableSeconds = playableFile?.let { task.durationMs / 1000 },
        onResume = {
            resumeError = null
            scope.launch {
                runSuspendCatching { service.resume(id) }
                    .onFailure { e ->
                        MineLog.w("VideoTaskCard", "继续查询视频任务失败: $id", e)
                        resumeError = e.message?.takeIf(String::isNotBlank) ?: "继续查询失败"
                    }
            }
        },
        onPlay = { playing = true },
    )
    if (playing && playableFile != null) MediaVideoPreview(playableFile) { playing = false }
}

@Composable
private fun VideoTaskContent(
    status: String,
    paused: Boolean,
    resumeError: String? = null,
    playableSeconds: Long?,
    onResume: () -> Unit,
    onPlay: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        if (playableSeconds != null) {
            MioTextButton(onClick = onPlay) { Text("播放视频 · $playableSeconds 秒") }
        } else {
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
            )
            if (!resumeError.isNullOrBlank()) {
                Text(
                    text = resumeError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.styleColors.colorScheme.error,
                )
            }
            if (paused) MioTextButton(onClick = onResume) { Text("继续查询") }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun VideoTaskCardPreview() {
    MioTheme {
        VideoTaskContent(
            status = videoTaskStatusText(VideoPhase.PAUSED.label, "已停止本地跟踪"),
            paused = true,
            playableSeconds = null,
            onResume = {},
            onPlay = {},
        )
    }
}
