package com.mine.minechat.core.network.comfy

import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import com.mine.minechat.core.comfy.ComfyWorkflow
import com.mine.minechat.core.domain.generation.ComfyProfileTest
import java.io.File
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject

internal class ComfyProfileVerifier(private val client: ComfyClient,private val cache: File) : ComfyProfileTest {
    override suspend fun verify(base: String,key: String,graph: ComfyWorkflow,args: JsonObject,video: Boolean): String = withContext(Dispatchers.IO) {
        val id = client.submit(base,key,graph.forSubmission(),args)
        var result: String? = null
        while (result == null) {
            val state = client.status(base,key,id,graph,video)
            when (state.phase) {
                ComfyPhase.QUEUED, ComfyPhase.RUNNING -> delay(2500)
                ComfyPhase.READY -> result=requireNotNull(state.file)
                else -> error(state.detail.ifBlank { "实例未找到试运行任务" })
            }
        }
        val temp = File.createTempFile("comfy-test-", if (video) ".mp4" else ".img",cache)
        try {
            client.download(base,key,result,temp)
            if (video) {
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(temp.path)
                    require((0 until extractor.trackCount).any { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/")==true })
                } finally { extractor.release() }
                "视频轨道可读"
            } else {
                val info = BitmapFactory.Options().apply { inJustDecodeBounds=true }
                BitmapFactory.decodeFile(temp.path,info)
                require(info.outWidth>0 && info.outHeight>0) { "无法读取输出图片" }
                "图片 "+info.outWidth+" × "+info.outHeight
            }
        } finally { temp.delete() }
    }
}
