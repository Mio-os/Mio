package com.mine.mio.feature.chat.message.parts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.mine.mio.core.contentui.rememberStablePrepared
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.generation.videoReceiptId
import com.mine.mio.core.mediaview.MediaImageThumbnail
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.chat.message.parts.richtext.ImagePreviewDialog
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

private val ComfyImageThumbHeight = 156.dp
private val ComfyImageThumbCorner = 12.dp

internal fun comfyImageStatusText(state: String, detail: String): String =
    listOf("图片", state, detail).filter(String::isNotBlank).joinToString(" · ")

@Composable
internal fun ComfyImageTaskCard(receipt: String, showImage: Boolean = true) {
    val id = remember(receipt) { videoReceiptId(receipt) } ?: return
    val api = koinInject<MioApi>()
    val service = api.media.comfyImageJobs
    val rows by service.jobs.collectAsStateWithLifecycle(emptyList())
    val job = rows.firstOrNull { it.id == id } ?: return
    val scope = rememberCoroutineScope()
    val ref = job.image?.takeIf { showImage }
    val media = api.media.library
    val preview = rememberStablePrepared<String>(
        ownerKey = id,
        ref,
        enabled = ref != null,
        prepare = { ref?.let { media.previewUrl(it) } },
    )
    var open by remember(ref) { mutableStateOf(false) }
    var resumeError by remember(id, job.state) { mutableStateOf<String?>(null) }

    ComfyImageTaskContent(
        status = comfyImageStatusText(job.state, job.detail),
        paused = job.state == "已暂停",
        resumeError = resumeError,
        previewUrl = preview,
        onResume = {
            resumeError = null
            scope.launch {
                runSuspendCatching { service.resume(id, job.owner) }
                    .onFailure { e ->
                        MineLog.w("ComfyImageTaskCard", "继续查询图片任务失败: $id", e)
                        resumeError = e.message?.takeIf(String::isNotBlank) ?: "继续查询失败"
                    }
            }
        },
        onOpenImage = { open = true },
    )
    if (open && ref != null) ImagePreviewDialog(src = ref, onDismiss = { open = false })
}

@Composable
private fun ComfyImageTaskContent(
    status: String,
    paused: Boolean,
    resumeError: String? = null,
    previewUrl: String?,
    onResume: () -> Unit,
    onOpenImage: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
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
        previewUrl?.let { url ->
            MediaImageThumbnail(
                source = url,
                description = "生成图片",
                modifier = Modifier
                    .height(ComfyImageThumbHeight)
                    .fillMaxWidth()
                    .clip(LocalMioStyleKit.current.shapes.shapeFor(ComfyImageThumbCorner))
                    .clickable(onClick = onOpenImage),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ComfyImageTaskCardPreview() {
    MioTheme {
        ComfyImageTaskContent(
            status = comfyImageStatusText("已暂停", "实例暂未找到任务，可继续查询"),
            paused = true,
            previewUrl = null,
            onResume = {},
            onOpenImage = {},
        )
    }
}
