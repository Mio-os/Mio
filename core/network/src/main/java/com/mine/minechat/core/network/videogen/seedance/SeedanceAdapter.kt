package com.mine.minechat.core.network.videogen.seedance

import com.mine.minechat.core.domain.generation.*
import com.mine.minechat.core.model.generation.VideoProfile
import com.mine.minechat.core.model.generation.effectivePath
import com.mine.minechat.core.network.videogen.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException

internal object SeedanceAdapter : VideoTaskApi {
    private fun endpoint(profile: VideoProfile) =
        profile.baseUrl.trimEnd('/').toHttpUrl().newBuilder().addPathSegments(profile.effectivePath().trimStart('/'))

    override fun create(profile: VideoProfile, prompt: String) = videoPost(endpoint(profile).build(),
        buildJsonObject {
            put("model", profile.wireId)
            putJsonArray("content") { addJsonObject { put("type", "text"); put("text", prompt) } }
            put("ratio", profile.aspectRatio)
            profile.duration?.let { put("duration", it) }
            profile.resolution?.let { put("resolution", it) }
        })

    override fun taskId(response: JsonObject) = response.string("id")

    override fun queryUrl(profile: VideoProfile, remoteId: String) = endpoint(profile).addPathSegment(remoteId).build()

    override fun parse(response: JsonObject, remoteId: String): RemoteVideo {
        require(taskId(response) == remoteId) { "任务标识不匹配" }
        return when (response.string("status")) {
            "queued" -> RemoteVideo(VideoPhase.QUEUED)
            "running" -> RemoteVideo(VideoPhase.RUNNING)
            "cancelled" -> RemoteVideo(VideoPhase.CANCELLED)
            "expired" -> RemoteVideo(VideoPhase.EXPIRED)
            "failed" -> RemoteVideo(VideoPhase.FAILED, errorCode = (response["error"] as? JsonObject)?.errorCode().orEmpty())
            "succeeded" -> RemoteVideo(VideoPhase.DOWNLOADING, response.getValue("content").jsonObject.getValue("video_url").jsonPrimitive.content)
            else -> throw IOException("无法识别方舟任务状态")
        }
    }
}
