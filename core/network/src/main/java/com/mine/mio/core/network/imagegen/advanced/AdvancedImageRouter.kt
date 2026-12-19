package com.mine.mio.core.network.imagegen.advanced

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.domain.repository.AdvancedImageGenerationRepository
import com.mine.mio.core.model.generation.AdvancedImageProtocol
import com.mine.mio.core.model.generation.effectivePath
import com.mine.mio.core.model.generation.formats
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.http.OutboundUrlGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import com.mine.mio.core.network.comfy.ComfyPhase
import java.io.File

internal interface ImageWireFormat {
    val path: String
    fun body(model: String, prompt: String, size: String): JsonObject
    fun imageField(path: String): ImageField?
}

internal enum class ImageField { BASE64, URL, ERROR }

internal class AdvancedImageRouter(
    private val gemini: GeminiImageAdapter,
    private val client: OkHttpClient,
    private val cache: File,
    urlValidator: (HttpUrl, HttpUrl?) -> String? = OutboundUrlGuard::checkUrl,
) : AdvancedImageGenerationRepository {
    constructor(http: HttpClients, cache: File) : this(GeminiImageAdapter(http, cache), privateImageClient(http), cache)

    private val comfy = com.mine.mio.core.network.comfy.ComfyClient(client)
    private val download = GeneratedImageDownload(client, urlValidator)

    override suspend fun <T> consume(access: AdvancedImageAccess, prompt: String, aspectRatio: String,
        deliver: suspend (ImageBytes) -> T): T = withContext(Dispatchers.IO) {
        val profile = access.profile
        val format = when (profile.protocol) {
            AdvancedImageProtocol.COMFYUI -> {
                val graph = requireNotNull(profile.workflow)
                val args = kotlinx.serialization.json.buildJsonObject {
                    if (graph.parameters.any { it.key == "prompt" }) put("prompt", kotlinx.serialization.json.JsonPrimitive(prompt))
                }
                val id = comfy.submit(profile.baseUrl, access.apiKey, graph, args)
                var result = comfy.status(profile.baseUrl, access.apiKey, id, graph, false)
                while (result.phase in setOf(ComfyPhase.RUNNING, ComfyPhase.QUEUED)) {
                    kotlinx.coroutines.delay(1500)
                    result = comfy.status(profile.baseUrl, access.apiKey, id, graph, false)
                }
                require(result.phase == ComfyPhase.READY) { result.detail.ifBlank { "未找到生成结果" } }
                val file = File.createTempFile("comfy-image-", ".tmp", cache)
                try {
                    comfy.download(profile.baseUrl, access.apiKey, requireNotNull(result.file), file)
                    return@withContext deliverImageFile(file, deliver)
                } finally { file.delete() }
            }
            AdvancedImageProtocol.GEMINI -> return@withContext gemini.consume(access, prompt, aspectRatio, deliver)
            AdvancedImageProtocol.OPENAI_IMAGES -> OpenAiImagesAdapter
            AdvancedImageProtocol.ARK_SEEDREAM -> ArkSeedreamAdapter
            AdvancedImageProtocol.DASHSCOPE_QWEN_IMAGE -> DashScopeQwenImageAdapter
        }
        val body = format.body(profile.wireId, prompt, profile.protocol.formats.getValue(aspectRatio))
        val route = profile.effectivePath().trimStart('/').ifEmpty { format.path }
        val url = profile.baseUrl.toHttpUrl().newBuilder().addPathSegments(route).build()
        val request = Request.Builder().url(url).header("Authorization", "Bearer ${access.apiKey}")
            .post(ImageRequestBody(body)).build()
        client.imageResponse(request) { response ->
            consumeImageResult(
                input = response.body.byteStream(),
                cache = cache,
                format = format,
                download = download,
                deliver = deliver,
                allowedOrigin = profile.baseUrl.toHttpUrlOrNull(),
            )
        }
    }
}
