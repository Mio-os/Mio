package com.mine.minechat.core.network.videogen.happyhorse

import com.mine.minechat.core.domain.generation.RemoteVideo
import com.mine.minechat.core.domain.generation.VideoPhase
import com.mine.minechat.core.model.generation.VideoProfile
import com.mine.minechat.core.model.generation.effectivePath
import com.mine.minechat.core.network.videogen.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException

internal object HappyHorseAdapter : VideoTaskApi {
    private fun endpoint(profile: VideoProfile) = profile.baseUrl.trimEnd('/').toHttpUrl().let { base ->
        base.newBuilder().apply {
            if (!base.encodedPath.endsWith("/api/v1") && !profile.effectivePath().startsWith("/api/v1/")) {
                addPathSegments("api/v1")
            }
        }
    }

    override fun create(profile: VideoProfile, prompt: String) = videoPost(
        endpoint(profile).addPathSegments(profile.effectivePath().trimStart('/').removePrefix("api/v1/")).build(),
        buildJsonObject {
            put("model", profile.wireId)
            putJsonObject("input") { put("prompt", prompt) }
            putJsonObject("parameters") {
                put("ratio", profile.aspectRatio)
                profile.duration?.let { put("duration", it) }
                profile.resolution?.let { put("resolution", it) }
            }
        }).header("X-DashScope-Async", "enable")

    override fun taskId(response: JsonObject) = (response["output"] as? JsonObject)?.string("task_id")

    override fun queryUrl(profile: VideoProfile, remoteId: String) =
        endpoint(profile).addPathSegment("tasks").addPathSegment(remoteId).build()

    override fun parse(response: JsonObject, remoteId: String): RemoteVideo {
        val output = response.getValue("output").jsonObject
        require(output.string("task_id") == remoteId) { "任务标识不匹配" }
        return when (output.string("task_status")) {
            "PENDING" -> RemoteVideo(VideoPhase.QUEUED)
            "RUNNING" -> RemoteVideo(VideoPhase.RUNNING)
            "CANCELED" -> RemoteVideo(VideoPhase.CANCELLED)
            "UNKNOWN" -> RemoteVideo(VideoPhase.EXPIRED, errorCode = "远端任务不存在或已过期")
            "FAILED" -> RemoteVideo(VideoPhase.FAILED, errorCode = output.errorCode())
            "SUCCEEDED" -> RemoteVideo(VideoPhase.DOWNLOADING, output.getValue("video_url").jsonPrimitive.content)
            else -> throw IOException("无法识别阿里云任务状态")
        }
    }
}
