package com.mine.mio.core.network.comfy

import com.mine.mio.core.comfy.ComfyWorkflow
import com.mine.mio.core.domain.generation.ComfyProfileTest
import com.mine.mio.core.domain.media.PlatformMediaCodec
import com.mine.mio.core.network.media.JvmMediaCodec
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

internal class ComfyProfileVerifier(
    private val client: ComfyClient,
    private val cache: File,
    private val mediaCodec: PlatformMediaCodec = JvmMediaCodec,
) : ComfyProfileTest {
    override suspend fun verify(base: String, key: String, graph: ComfyWorkflow, args: JsonObject, video: Boolean): String = withContext(Dispatchers.IO) {
        val id = client.submit(base, key, graph.forSubmission(), args)
        var result: String? = null
        while (result == null) {
            val state = client.status(base, key, id, graph, video)
            when (state.phase) {
                ComfyPhase.QUEUED, ComfyPhase.RUNNING -> delay(2500)
                ComfyPhase.READY -> result = requireNotNull(state.file)
                else -> error(state.detail.ifBlank { "实例未找到试运行任务" })
            }
        }
        val temp = File.createTempFile("comfy-test-", if (video) ".mp4" else ".img", cache)
        try {
            client.download(base, key, result, temp)
            if (video) {
                require(mediaCodec.isVideoReadable(temp)) { "无法读取输出视频" }
                "视频轨道可读"
            } else {
                val info = mediaCodec.probeImage(temp)
                require(info != null && info.width > 0 && info.height > 0) { "无法读取输出图片" }
                "图片 ${info.width} × ${info.height}"
            }
        } finally {
            temp.delete()
        }
    }
}
