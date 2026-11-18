package com.mine.minechat.core.network.imagegen.advanced

import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.repository.AdvancedImageGenerationRepository
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.generation.AdvancedImageProfile
import com.mine.minechat.core.network.http.HttpClients
import com.mine.minechat.core.network.transport.Auth
import com.mine.minechat.core.network.transport.Endpoint
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.File

class GeminiImageAdapter(http: HttpClients, private val cacheDir: File) : AdvancedImageGenerationRepository {
    private val client = http.derived(120) {
        interceptors().clear()
        followRedirects(false)
        retryOnConnectionFailure(false)
    }

    override suspend fun <T> consume(provider: Provider, profile: AdvancedImageProfile, prompt: String,
        aspectRatio: String, deliver: suspend (ImageBytes) -> T): T = withContext(Dispatchers.IO) {
        val url = Endpoint.baseUrl(provider).toHttpUrl().newBuilder().addPathSegment("models")
            .addPathSegment("${profile.wireId}:generateContent").build()
        val request = Request.Builder().url(url)
            .apply { Auth.headers(provider).forEach { (key, value) -> header(key, value) } }
            .post(GeminiRequestBody(geminiImageBody(prompt, aspectRatio).toString().toByteArray())).build()
        val call = client.newCall(request)
        val cancellation = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
        try {
            call.execute().use { response ->
                check(response.isSuccessful) { "HTTP ${response.code}" }
                consumeGeminiImage(response.body.byteStream(), cacheDir, deliver)
            }
        } finally { cancellation.cancel() }
    }
}

private class GeminiRequestBody(private val payload: ByteArray) : RequestBody() {
    override fun contentType() = "application/json".toMediaType()
    override fun contentLength() = payload.size.toLong()
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) { sink.write(payload) }
}

internal fun geminiImageBody(prompt: String, ratio: String) = buildJsonObject {
    putJsonArray("contents") { addJsonObject { putJsonArray("parts") { addJsonObject { put("text", prompt) } } } }
    putJsonObject("generationConfig") {
        putJsonArray("responseModalities") { add("TEXT"); add("IMAGE") }
        putJsonObject("imageConfig") { put("aspectRatio", ratio) }
    }
}
