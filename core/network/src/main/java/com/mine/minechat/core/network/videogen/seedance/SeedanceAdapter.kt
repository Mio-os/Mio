package com.mine.minechat.core.network.videogen.seedance

import com.mine.minechat.core.domain.generation.*
import com.mine.minechat.core.model.generation.VideoProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

class SeedanceAdapter(base: OkHttpClient) : VideoGateway {
    private val client = base.newBuilder().apply {
        interceptors().clear()
        networkInterceptors().clear()
    }.retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val sent = chain.request().tag(AtomicBoolean::class.java)
            if (sent != null && !sent.compareAndSet(false, true)) throw IOException("重复提交已阻止")
            chain.proceed(chain.request())
        }.build()

    private fun endpoint(profile: VideoProfile) =
        profile.baseUrl.trimEnd('/').toHttpUrl().newBuilder().addPathSegments("contents/generations/tasks")

    override suspend fun create(profile: VideoProfile, key: String, prompt: String): String = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("model", profile.wireId)
            putJsonArray("content") { addJsonObject { put("type", "text"); put("text", prompt) } }
            put("ratio", profile.aspectRatio)
            profile.duration?.let { put("duration", it) }
            profile.resolution?.let { put("resolution", it) }
        }
        val request = Request.Builder().url(endpoint(profile).build()).header("Authorization", "Bearer $key")
            .tag(AtomicBoolean::class.java, AtomicBoolean())
            .post(payload.toString().toRequestBody("application/json".toMediaType())).build()
        val id = json(request)["id"]?.jsonPrimitive?.contentOrNull
        if (id.isNullOrBlank() || !remoteId.matches(id)) throw IOException("方舟返回的任务标识无效")
        id
    }

    override suspend fun query(profile: VideoProfile, key: String, remoteId: String): RemoteVideo = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(endpoint(profile).addPathSegment(remoteId).build())
            .header("Authorization", "Bearer $key").get().build()
        val result = json(request)
        require(result["id"]?.jsonPrimitive?.content == remoteId) { "任务标识不匹配" }
        when (result["status"]?.jsonPrimitive?.content) {
            "queued" -> RemoteVideo(VideoPhase.QUEUED)
            "running" -> RemoteVideo(VideoPhase.RUNNING)
            "cancelled" -> RemoteVideo(VideoPhase.CANCELLED)
            "expired" -> RemoteVideo(VideoPhase.EXPIRED)
            "failed" -> RemoteVideo(VideoPhase.FAILED, errorCode = (result["error"] as? JsonObject)
                ?.get("code")?.jsonPrimitive?.content.orEmpty().takeIf { it.matches(Regex("[A-Za-z0-9._-]{1,100}")) }.orEmpty())
            "succeeded" -> RemoteVideo(VideoPhase.DOWNLOADING, result.getValue("content").jsonObject.getValue("video_url").jsonPrimitive.content)
            else -> throw IOException("无法识别方舟任务状态")
        }
    }

    private fun json(request: Request): JsonObject = client.newCall(request).execute().use {
        if (!it.isSuccessful) throw VideoHttpFailure(it.code)
        Json.parseToJsonElement(it.body.string()).jsonObject
    }

    override suspend fun download(url: String, destination: File): Unit = withContext(Dispatchers.IO) {
        val address = url.toHttpUrl()
        require(address.isHttps && address.username.isEmpty() && address.password.isEmpty()) { "下载地址须使用 HTTPS" }
        client.newCall(Request.Builder().url(address).get().build()).execute().use { response ->
            if (!response.isSuccessful) throw VideoHttpFailure(response.code)
            destination.outputStream().use { output -> response.body.byteStream().copyTo(output); output.fd.sync() }
        }
    }

    private companion object { val remoteId = Regex("[a-zA-Z0-9_-]{1,256}") }
}
