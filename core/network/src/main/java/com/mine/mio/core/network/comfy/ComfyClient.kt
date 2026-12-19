package com.mine.mio.core.network.comfy

import com.mine.mio.core.comfy.*
import com.mine.mio.core.domain.generation.VideoHttpFailure
import com.mine.mio.core.network.http.OutboundUrlGuard
import com.mine.mio.core.network.http.copyToBounded
import com.mine.mio.core.network.http.readUtf8Bounded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.UUID

enum class ComfyPhase { QUEUED, RUNNING, READY, FAILED, MISSING }
data class ComfyStatus(val phase: ComfyPhase, val file: String? = null, val detail: String = "")

class ComfyClient(base: OkHttpClient, private val imageFile: suspend (String) -> File = { error("缺少图片来源") }) {
    private val http = base.newBuilder().apply { interceptors().clear(); networkInterceptors().clear() }
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()

    private fun url(base: String, vararg parts: String): HttpUrl =
        base.trimEnd('/').toHttpUrl().newBuilder().apply { parts.forEach(::addPathSegment) }.build()

    private fun request(url: HttpUrl, key: String) = Request.Builder().url(url).apply {
        if (key.isNotBlank()) header("Authorization", "Bearer $key")
    }

    private fun json(builder: Request.Builder): JsonObject = http.newCall(builder.build()).execute().use {
        if (!it.isSuccessful) {
            val errors = runCatching { Json.parseToJsonElement(it.peekBody(32768).string()).jsonObject["node_errors"] as? JsonObject }.getOrNull()
            val detail = errors.orEmpty().entries.firstOrNull()?.let { (id,node) ->
                val reason = ((node as? JsonObject)?.get("errors") as? JsonArray)?.firstOrNull() as? JsonObject
                reason?.text("message")?.take(200)?.let { message -> "节点 $id · $message" }
            }.orEmpty()
            throw VideoHttpFailure(it.code,detail)
        }
        Json.parseToJsonElement(it.body.readUtf8Bounded(MAX_COMFY_JSON_BYTES, "ComfyUI")).jsonObject
    }

    suspend fun definitions(base: String, key: String) = withContext(Dispatchers.IO) {
        json(request(url(base, "object_info"), key))
    }

    suspend fun submit(base: String, key: String, workflow: ComfyWorkflow, args: JsonObject,
        requestId: String = UUID.randomUUID().toString()): String = withContext(Dispatchers.IO) {
        workflow.compile(args)
        val uploaded = mutableMapOf<String, String>()
        val mapped = args.toMutableMap()
        for (param in workflow.parameters.filter { it.type == "image" }) {
            val ref = (args[param.key] ?: param.default)?.jsonPrimitive?.content ?: continue
            require(ref.startsWith("mio-image://") || ref.startsWith("mio-media://")) { "请选择图库图片" }
            val name = uploaded.getOrPut(ref) {
                val file = imageFile(ref)
                val mime = when (file.extension.lowercase()) {
                    "jpg","jpeg" -> "image/jpeg"
                    "webp" -> "image/webp"
                    else -> "image/png"
                }
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("image", UUID.randomUUID().toString() + "." + file.extension, file.asRequestBody(mime.toMediaType()))
                    .addFormDataPart("type", "input").build()
                val saved = json(request(url(base, "upload","image"), key).post(body))
                listOfNotNull(saved.text("subfolder")?.takeIf(String::isNotEmpty), saved.getValue("name").jsonPrimitive.content).joinToString("/")
            }
            mapped[param.key] = JsonPrimitive(name)
        }
        val body = buildJsonObject {
            put("prompt", workflow.compile(JsonObject(mapped))); put("prompt_id", requestId)
        }
        val payload = body.toString().toRequestBody("application/json".toMediaType())
        val submission = object : RequestBody() {
            override fun isOneShot() = true
            override fun contentType() = payload.contentType()
            override fun contentLength() = payload.contentLength()
            override fun writeTo(sink: okio.BufferedSink) = payload.writeTo(sink)
        }
        val response = json(request(url(base,"prompt"), key).post(submission))
        response.text("prompt_id")?.takeIf(String::isNotBlank) ?: throw IOException("实例未返回 prompt_id")
    }

    suspend fun status(base: String, key: String, id: String, flow: ComfyWorkflow, video: Boolean): ComfyStatus = withContext(Dispatchers.IO) {
        fun history() = json(request(url(base,"history",id), key))[id] as? JsonObject
        var history = history()
        if (history == null) {
            val queue = json(request(url(base,"queue"),key))
            fun contains(field: String) = (queue[field] as? JsonArray).orEmpty().any {
                (it as? JsonArray)?.getOrNull(1)?.jsonPrimitive?.contentOrNull == id
            }
            if (contains("queue_running")) return@withContext ComfyStatus(ComfyPhase.RUNNING)
            if (contains("queue_pending")) return@withContext ComfyStatus(ComfyPhase.QUEUED)
            history = history() ?: return@withContext ComfyStatus(ComfyPhase.MISSING)
        }
        val state = history["status"] as? JsonObject
        if (state?.text("status_str") == "error") return@withContext ComfyStatus(ComfyPhase.FAILED, detail = "ComfyUI 执行失败")
        val output = (history["outputs"] as? JsonObject)?.get(flow.output) as? JsonObject
        val files = output.orEmpty().values.filterIsInstance<JsonArray>().flatten().filterIsInstance<JsonObject>().filter {
            val ext = it.text("filename")?.substringAfterLast('.')?.lowercase()
            if (video) ext == "mp4" else ext in setOf("png","webp","jpg","jpeg")
        }
        val file = files.getOrNull(flow.resultIndex)
        if (file == null) return@withContext ComfyStatus(ComfyPhase.FAILED, detail = "所选节点没有对应的作品")
        val view = url(base,"view").newBuilder().apply {
            for (field in listOf("filename","subfolder","type")) file.text(field)?.let { addQueryParameter(field,it) }
        }.build()
        ComfyStatus(ComfyPhase.READY, view.toString())
    }

    suspend fun download(base: String, key: String, resultUrl: String, target: File) = withContext(Dispatchers.IO) {
        val fileUrl = resultUrl.toHttpUrl()
        require(fileUrl.newBuilder().query(null).build() == url(base,"view")) { "结果地址不属于原实例" }
        OutboundUrlGuard.checkUrl(fileUrl, allowedOrigin = base.trimEnd('/').toHttpUrlOrNull())?.let {
            throw IllegalArgumentException(it)
        }
        http.newCall(request(fileUrl,key).build()).execute().use {
            if (!it.isSuccessful) throw VideoHttpFailure(it.code)
            check(it.body.contentLength() <= MAX_COMFY_MEDIA_BYTES) { "ComfyUI 作品体积超过上限" }
            try {
                target.outputStream().use { out ->
                    it.body.byteStream().copyToBounded(out, MAX_COMFY_MEDIA_BYTES, "ComfyUI 作品")
                    out.fd.sync()
                }
            } catch (e: Throwable) {
                target.delete()
                throw e
            }
        }
    }

    private companion object {
        const val MAX_COMFY_JSON_BYTES = 16L * 1024 * 1024
        const val MAX_COMFY_MEDIA_BYTES = 512L * 1024 * 1024
    }
}
