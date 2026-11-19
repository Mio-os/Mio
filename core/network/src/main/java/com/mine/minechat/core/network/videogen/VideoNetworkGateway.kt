package com.mine.minechat.core.network.videogen

import com.mine.minechat.core.domain.generation.*
import com.mine.minechat.core.model.generation.VideoProfile
import com.mine.minechat.core.model.generation.VideoProtocol
import com.mine.minechat.core.network.videogen.happyhorse.HappyHorseAdapter
import com.mine.minechat.core.network.videogen.seedance.SeedanceAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

internal fun JsonObject.errorCode() = string("code").orEmpty().takeIf { it.matches(Regex("[A-Za-z0-9._-]{1,100}")) }.orEmpty()

class VideoNetworkGateway(base: OkHttpClient) : VideoGateway {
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

    override suspend fun query(profile: VideoProfile, key: String, remoteId: String): RemoteVideo = withContext(Dispatchers.IO) {
        val adapter = api(profile)
        val request = Request.Builder().url(adapter.queryUrl(profile, remoteId)).header("Authorization", "Bearer $key").build()
        adapter.parse(json(request), remoteId)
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
