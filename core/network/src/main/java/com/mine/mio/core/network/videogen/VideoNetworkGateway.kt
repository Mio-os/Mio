package com.mine.mio.core.network.videogen

import com.mine.mio.core.domain.generation.*
import com.mine.mio.core.model.generation.VideoProfile
import com.mine.mio.core.model.generation.VideoProtocol
import com.mine.mio.core.network.videogen.happyhorse.HappyHorseAdapter
import com.mine.mio.core.network.videogen.seedance.SeedanceAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import com.mine.mio.core.network.comfy.ComfyPhase
import com.mine.mio.core.network.http.OutboundUrlGuard
import com.mine.mio.core.network.http.copyToBounded
import com.mine.mio.core.network.http.readUtf8Bounded
import com.mine.mio.core.network.transport.HttpFailure
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

internal interface VideoTaskApi {
    fun create(profile: VideoProfile, prompt: String): Request.Builder
    fun taskId(response: JsonObject): String?
    fun queryUrl(profile: VideoProfile, remoteId: String): HttpUrl
    fun parse(response: JsonObject, remoteId: String): RemoteVideo
}

internal fun videoPost(url: HttpUrl, body: JsonObject) = Request.Builder().url(url)
    .post(body.toString().toRequestBody("application/json".toMediaType()))

internal fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.errorDetail(): String {
    val code = string("code").orEmpty().trim()
    val message = (string("message") ?: string("msg") ?: string("detail")).orEmpty().trim()
    return when {
        code.isNotEmpty() && message.isNotEmpty() && !message.startsWith(code) -> "$code：$message"
        message.isNotEmpty() -> message
        else -> code
    }.take(MaxVideoErrorLength)
}

internal fun extractVideoErrorDetail(body: String): String {
    val trimmed = body.trim()
    if (trimmed.isEmpty()) return ""
    val json = runCatching { Json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
    if (json != null) {
        val candidates = listOfNotNull(
            json["error"] as? JsonObject,
            json["output"] as? JsonObject,
            json,
        )
        for (obj in candidates) {
            val detail = obj.errorDetail()
            if (detail.isNotEmpty()) return detail
        }
        val plainError = json.string("error").orEmpty().trim()
        if (plainError.isNotEmpty()) return plainError.take(MaxVideoErrorLength)
        return ""
    }
    return HttpFailure.extractErrorDetail(trimmed).orEmpty()
}

private const val MaxVideoErrorLength = 240
private const val MaxVideoJsonBytes = 4L * 1024 * 1024
private const val MaxVideoDownloadBytes = 512L * 1024 * 1024

class VideoNetworkGateway internal constructor(
    base: OkHttpClient,
    private val comfy: com.mine.mio.core.network.comfy.ComfyClient,
    private val urlValidator: (HttpUrl, HttpUrl?) -> String?,
) : VideoGateway {
    constructor(
        base: OkHttpClient,
        comfy: com.mine.mio.core.network.comfy.ComfyClient = com.mine.mio.core.network.comfy.ComfyClient(base),
    ) : this(base, comfy, OutboundUrlGuard::checkUrl)
    private val client = base.newBuilder().apply {
        interceptors().clear()
        networkInterceptors().clear()
    }.retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val sent = chain.request().tag(AtomicBoolean::class.java)
            if (sent != null && !sent.compareAndSet(false, true)) throw IOException("重复提交已阻止")
            chain.proceed(chain.request())
        }.build()

    private fun api(profile: VideoProfile): VideoTaskApi = when (profile.protocol) {
        VideoProtocol.COMFYUI -> error("ComfyUI 使用工作流协议")
        VideoProtocol.SEEDANCE -> SeedanceAdapter
        VideoProtocol.HAPPYHORSE -> HappyHorseAdapter
    }

    override suspend fun create(profile: VideoProfile, key: String, prompt: String): String = withContext(Dispatchers.IO) {
        val adapter = api(profile)
        val request = adapter.create(profile, prompt).header("Authorization", "Bearer $key")
            .tag(AtomicBoolean::class.java, AtomicBoolean()).build()
        val id = adapter.taskId(json(request))
        if (id.isNullOrBlank() || !remoteId.matches(id)) throw IOException("服务商返回的任务标识无效")
        id
    }

    override suspend fun createBound(profile: VideoProfile, key: String, prompt: String, args: JsonObject, requestId: String): String =
        if (profile.protocol == VideoProtocol.COMFYUI) comfy.submit(profile.baseUrl, key, requireNotNull(profile.workflow), args, requestId)
        else create(profile, key, prompt)

    override suspend fun downloadFor(profile: VideoProfile, key: String, url: String, destination: File) {
        if (profile.protocol == VideoProtocol.COMFYUI) comfy.download(profile.baseUrl, key, url, destination)
        else downloadInternal(url, destination, allowedOrigin = profile.baseUrl.toHttpUrlOrNull())
    }

    override suspend fun query(profile: VideoProfile, key: String, remoteId: String): RemoteVideo = withContext(Dispatchers.IO) {
        if (profile.protocol == VideoProtocol.COMFYUI) {
            val state = comfy.status(profile.baseUrl, key, remoteId, requireNotNull(profile.workflow), true)
            return@withContext when (state.phase) {
                ComfyPhase.QUEUED -> RemoteVideo(VideoPhase.QUEUED)
                ComfyPhase.RUNNING -> RemoteVideo(VideoPhase.RUNNING)
                ComfyPhase.READY -> RemoteVideo(VideoPhase.DOWNLOADING, state.file.toString())
                ComfyPhase.FAILED -> RemoteVideo(VideoPhase.FAILED, errorCode = state.detail)
                ComfyPhase.MISSING -> RemoteVideo(VideoPhase.PAUSED, errorCode = "任务暂未找到，请核实后继续查询")
            }
        }
        val adapter = api(profile)
        val request = Request.Builder().url(adapter.queryUrl(profile, remoteId)).header("Authorization", "Bearer $key").build()
        adapter.parse(json(request), remoteId)
    }

    private fun json(request: Request): JsonObject = client.newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
            val errBody = runCatching { response.peekBody(64L * 1024L).string() }.getOrDefault("")
            throw VideoHttpFailure(response.code, extractVideoErrorDetail(errBody))
        }
        Json.parseToJsonElement(response.body.readUtf8Bounded(MaxVideoJsonBytes, "视频接口")).jsonObject
    }

    override suspend fun download(url: String, destination: File): Unit =
        downloadInternal(url, destination, allowedOrigin = null)

    private suspend fun downloadInternal(url: String, destination: File, allowedOrigin: HttpUrl?): Unit = withContext(Dispatchers.IO) {
        val address = url.toHttpUrl()
        require(
            (address.isHttps || OutboundUrlGuard.isSameOrigin(address, allowedOrigin)) &&
                address.username.isEmpty() && address.password.isEmpty(),
        ) { "下载地址须使用 HTTPS" }
        urlValidator(address, allowedOrigin)?.let { throw IllegalArgumentException(it) }
        client.newCall(Request.Builder().url(address).get().build()).execute().use { response ->
            if (!response.isSuccessful) throw VideoHttpFailure(response.code)
            check(response.body.contentLength() <= MaxVideoDownloadBytes) { "视频文件体积超过上限" }
            try {
                destination.outputStream().use { output ->
                    response.body.byteStream().copyToBounded(output, MaxVideoDownloadBytes, "视频文件")
                    output.fd.sync()
                }
            } catch (e: Throwable) {
                destination.delete()
                throw e
            }
        }
    }

    private companion object { val remoteId = Regex("[a-zA-Z0-9_-]{1,256}") }
}
