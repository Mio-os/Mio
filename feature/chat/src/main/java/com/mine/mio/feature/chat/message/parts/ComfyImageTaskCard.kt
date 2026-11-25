package com.mine.mio.feature.chat.message.parts

import com.mine.mio.feature.chat.message.parts.richtext.ImagePreviewDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.domain.generation.*
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.mediaview.MediaImageThumbnail
import org.koin.compose.koinInject
import kotlinx.coroutines.launch

@Composable internal fun ComfyImageTaskCard(receipt: String, showImage: Boolean = true) {
    val id = remember(receipt) { videoReceiptId(receipt) } ?: return
    val service = koinInject<ComfyImageJobs>()
    val rows by service.jobs.collectAsStateWithLifecycle(emptyList())
    val job = rows.firstOrNull { it.id == id } ?: return
    val scope = rememberCoroutineScope()
    Text("图片 · "+job.state+" "+job.detail)
    if (job.state == "已暂停") TextButton(onClick={scope.launch { service.resume(id,job.owner) }}) { Text("继续查询") }
    job.image?.takeIf { showImage }?.let { ref ->
        val media = koinInject<MediaRepository>()
        val preview by produceState<String?>(null,ref) { value=media.previewUrl(ref) }
        var open by remember { mutableStateOf(false) }
        preview?.let { MediaImageThumbnail(it,"生成图片",Modifier.height(156.dp).fillMaxWidth().clickable { open=true }) }
        if (open) ImagePreviewDialog(src=ref,onDismiss={open=false})
    }
}
