package com.mine.minechat.core.network.imagegen.advanced

import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.repository.AdvancedImageGenerationRepository
import com.mine.minechat.core.domain.repository.AdvancedImageAccess
import com.mine.minechat.core.model.generation.effectivePath
import com.mine.minechat.core.network.http.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.File

class GeminiImageAdapter(http: HttpClients, private val cacheDir: File) : AdvancedImageGenerationRepository {
    private val client = privateImageClient(http)

    override suspend fun <T> consume(access: AdvancedImageAccess, prompt: String,
        aspectRatio: String, deliver: suspend (ImageBytes) -> T): T = withContext(Dispatchers.IO) {
        val route = access.profile.effectivePath().trimStart('/').replace("{model}", access.profile.wireId)
        val url = access.profile.baseUrl.toHttpUrl().newBuilder().addPathSegments(route).build()
        val request = Request.Builder().url(url)
            .header("x-goog-api-key", access.apiKey)
            .post(ImageRequestBody(geminiImageBody(prompt, aspectRatio))).build()
        client.imageResponse(request) { response -> consumeGeminiImage(response.body.byteStream(), cacheDir, deliver) }
    }
}

internal fun geminiImageBody(prompt: String, ratio: String) = buildJsonObject {
    putJsonArray("contents") { addJsonObject { putJsonArray("parts") { addJsonObject { put("text", prompt) } } } }
    putJsonObject("generationConfig") {
        putJsonArray("responseModalities") { add("TEXT"); add("IMAGE") }
        putJsonObject("imageConfig") { put("aspectRatio", ratio) }
    }
}
