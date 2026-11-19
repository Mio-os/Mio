package com.mine.minechat.feature.chat.message.parts

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.domain.generation.VideoGenerationService
import com.mine.minechat.core.mediaview.MediaVideoPreview
import com.mine.minechat.core.domain.generation.videoReceiptId
import org.koin.compose.koinInject

@Composable
internal fun VideoTaskCard(receipt: String) {
    val id = remember(receipt) { videoReceiptId(receipt) } ?: return
    val service = koinInject<VideoGenerationService>()
    val row by remember(service, id) { service.observe(id) }.collectAsStateWithLifecycle(null)
    val task = row ?: return
    var playing by remember(id) { mutableStateOf(false) }
    val file = service.file(task)
    if (file == null) Text(listOf("视频", task.phase.label, task.detail).filter(String::isNotBlank).joinToString(" · "))
    else {
        TextButton(onClick = { playing = true }) { Text("播放视频 · ${task.durationMs / 1000} 秒") }
        if (playing) MediaVideoPreview(file) { playing = false }
    }
}
