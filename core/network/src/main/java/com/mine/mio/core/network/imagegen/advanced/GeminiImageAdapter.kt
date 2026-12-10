package com.mine.mio.core.network.imagegen.advanced

import com.fasterxml.jackson.core.JsonToken
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.domain.repository.AdvancedImageGenerationRepository
import com.mine.mio.core.model.generation.effectivePath
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.imagegen.imageJsonFactory
import com.mine.mio.core.network.imagegen.limitedImageOutput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.File
import java.io.InputStream

private val geminiPartPath = Regex("/candidates/0/content/parts/[0-9]+")
private val geminiSupportedImageMimes = setOf("image/png", "image/jpeg", "image/webp")

class GeminiImageAdapter(http: HttpClients, private val cacheDir: File) : AdvancedImageGenerationRepository {
    private val client = privateImageClient(http)

    override suspend fun <T> consume(
        access: AdvancedImageAccess,
        prompt: String,
        aspectRatio: String,
        deliver: suspend (ImageBytes) -> T,
    ): T = withContext(Dispatchers.IO) {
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

internal suspend fun <T> consumeGeminiImage(
    input: InputStream,
    cacheDir: File,
    deliver: suspend (ImageBytes) -> T,
): T {
    val scratch = File.createTempFile("gemini-image-", ".tmp", cacheDir)
    try {
        imageJsonFactory.createParser(input).use { parser ->
            var part: String? = null
            var selected = false
            var thought = false
            var received = false
            var mime: String? = null
            while (parser.nextToken() != null) {
                val path = parser.parsingContext.pathAsPointer().toString()
                if (parser.hasToken(JsonToken.START_OBJECT) && geminiPartPath.matches(path)) {
                    if (selected) { parser.skipChildren(); continue }
                    part = path; thought = false; received = false; mime = null
                } else if (part != null) {
                    when (path) {
                        "$part/thought" -> thought = parser.hasToken(JsonToken.VALUE_TRUE)
                        "$part/inlineData/mimeType" -> mime = parser.valueAsString
                        "$part/inlineData/data" -> if (parser.hasToken(JsonToken.VALUE_STRING)) {
                            received = scratch.outputStream().use { parser.readBinaryValue(limitedImageOutput(it)) > 0 }
                        }
                        part -> if (parser.hasToken(JsonToken.END_OBJECT)) {
                            selected = !thought && received && mime in geminiSupportedImageMimes
                            part = null
                        }
                    }
                }
            }
            check(selected) { "Gemini 未返回可展示的图片" }
        }
        return deliverImageFile(scratch, deliver)
    } finally {
        scratch.delete()
    }
}
