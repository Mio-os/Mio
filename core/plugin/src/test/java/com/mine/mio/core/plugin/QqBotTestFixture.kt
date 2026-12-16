package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.*
import com.mine.mio.core.model.RunOutputArtifact
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import java.util.Collections

internal class QqBotTestFixture : AutoCloseable {
    val requests = Collections.synchronizedList(mutableListOf<PluginHttpRequest>())
    val host = QqBotTestHost()
    val sockets = mutableListOf<QqBotTestSocket>()
    var response: (PluginHttpRequest) -> PluginHttpResponse = ::success
    private val directory = Files.createTempDirectory("qq-output-test").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val manager = PluginManager(
        File(directory, "plugins"),
        httpClient = PluginHttpClient { request -> requests += request; response(request) },
        hostApiProvider = { host },
        webSocketClient = PluginWebSocketClient { _, listener -> QqBotTestSocket(listener).also { sockets += it } },
        jsEngine = NodeTestJsEngine(),
    )
    val bridge = PluginRuntimeBridge(manager, scope)

    init {
        kotlinx.coroutines.runBlocking {
            val staged = manager.stageFromZip(zip().readBytes(), File(directory, "staging"))
            manager.installFrom(staged.stagingDir, emptySet(), confirmHighRisk = true)
            config("app_id", "fixture-app")
            config("app_secret", "fixture-secret")
            config("assistant_id", "assistant")
            config("api_base", "https://qq.invalid")
            config("token_url", "https://qq.invalid/app/getAppAccessToken")
        }
    }

    fun config(key: String, value: String) = kotlinx.coroutines.runBlocking { manager.setConfigValue("qq_bot", key, value) }
    fun bodies(suffix: String) = requests.filter { it.url.endsWith(suffix) }
        .map { Json.parseToJsonElement(it.body.orEmpty()).jsonObject }

    suspend fun inbound(id: String = "incoming-1", type: String = "C2C_MESSAGE_CREATE", target: String = "user") {
        val payload = buildJsonObject {
            put("op", 0); put("s", 1); put("t", type)
            putJsonObject("d") {
                put("id", id); put("content", "用户问题"); put("group_openid", target)
                putJsonObject("author") { put("user_openid", target); put("member_openid", target) }
            }
        }
        bridge.dispatchEvent("qq_bot", PluginRuntimeEvent(
            type = PluginSignalEvents.WS_MESSAGE, connectionId = "qq_gateway", text = payload.toString(),
        ))
    }

    suspend fun output(
        id: String, text: String = "", artifacts: List<RunOutputArtifact> = emptyList(),
        run: String = host.sent.last().runId, origin: String = run,
    ) = bridge.dispatchEvent("qq_bot", PluginRuntimeEvent(
        type = PluginSignalEvents.OUTPUT_READY, sessionId = host.sent.first { it.runId == origin }.sessionId,
        runId = run, originRunId = origin, outputId = id, text = text, artifacts = artifacts, initiatedBySelf = true,
    ))

    suspend fun ended(run: String = host.sent.last().runId, text: String = "汇总不应再发") =
        bridge.dispatchEvent("qq_bot", PluginRuntimeEvent(
            type = PluginSignalEvents.TURN_COMMITTED, sessionId = host.sent.first { it.runId == run }.sessionId,
            runId = run, text = text, reason = "completed", initiatedBySelf = true,
        ))

    override fun close() { scope.cancel(); directory.deleteRecursively() }

    companion object {
        fun zip(): File = listOf(File("examples/plugins/qq_bot.zip"), File("../../examples/plugins/qq_bot.zip"))
            .firstOrNull(File::isFile) ?: error("找不到 qq_bot.zip")

        fun success(request: PluginHttpRequest): PluginHttpResponse = PluginHttpResponse(200, true, body = when {
            request.url.endsWith("/app/getAppAccessToken") -> """{"access_token":"fixture-token","expires_in":7200}"""
            request.url.endsWith("/gateway") -> """{"url":"wss://qq.invalid/gateway"}"""
            request.url.endsWith("/upload_prepare") -> {
                val size = Json.parseToJsonElement(request.body!!).jsonObject.getValue("file_size").jsonPrimitive.long
                val block = if (size > 4 * 1024 * 1024) 4L * 1024 * 1024 else 2L
                buildJsonObject {
                    put("upload_id", "upload-fixture"); put("block_size", block.toString())
                    putJsonArray("parts") {
                        repeat(((size + block - 1) / block).toInt()) { index -> add(buildJsonObject {
                            put("index", index); put("block_size", block.toString())
                            put("presigned_url", "https://upload.invalid/part-$index")
                        }) }
                    }
                }.toString()
            }
            request.url.endsWith("/files") -> """{"file_info":"fixture-file"}"""
            else -> """{"id":"sent"}"""
        })
        fun failure() = PluginHttpResponse(500, false, body = """{"message":"fixture failure","code":999}""")
    }
}

internal class QqBotTestSocket(val listener: PluginWebSocketListener) : PluginWebSocketHandle {
    override fun send(text: String) = true
    override fun close(code: Int, reason: String) = Unit
}

internal class QqBotTestHost : PluginHostApi {
    data class Sent(val runId: String, val sessionId: String, val input: PluginAgentSendInput)
    val sent = Collections.synchronizedList(mutableListOf<Sent>())
    val created = mutableListOf<PluginSessionSummary>()
    val logs = mutableListOf<Pair<String, String>>()
    var imageReads = 0
    var videoReads = 0
    var fileSize = 3L
    val fileReads = mutableListOf<Triple<String, Long, Long>>()
    override val media = object : PluginMediaApi {
        override suspend fun getInfo(reference: String) = PluginMediaInfoDto(reference, "image.png", "image/png", 3)
        override suspend fun outboundUrl(reference: String) =
            if (reference.contains("public")) "https://image.invalid/file.png" else null
        override suspend fun toBase64(reference: String): PluginMediaBase64Dto {
            imageReads++
            return PluginMediaBase64Dto(reference, "image/png", "AQID", 3)
        }
        override suspend fun getVideoInfo(reference: String) = PluginVideoInfoDto("video", reference, hasLocal = true)
        override suspend fun videoToBase64(reference: String): PluginVideoBase64Dto {
            videoReads++
            return PluginVideoBase64Dto(reference, "video/mp4", "BAUG", 3)
        }
        override suspend fun fileInfo(reference: String) = PluginMediaFileDto(
            reference, if (reference.startsWith("mio-video:")) "video.mp4" else "image.png",
            if (reference.startsWith("mio-video:")) "video/mp4" else "image/png", fileSize, "md5", "sha1", "md5first",
        )
        override suspend fun fileDigest(reference: String, offset: Long, length: Long) = "part-md5-$offset-$length"
        override suspend fun openBody(reference: String, offset: Long, length: Long): PluginMediaBody {
            fileReads += Triple(reference, offset, length)
            val bodyLength = length
            return object : PluginMediaBody {
                override val length = bodyLength
                override fun writeTo(destination: java.io.OutputStream) {
                    repeat(length.toInt()) { destination.write(1) }
                }
            }
        }
    }
    override fun log(pluginId: String, level: String, message: String) { logs += level to message }
    override suspend fun listSessions(assistantId: String?, limit: Int) = created.toList()
    override suspend fun getSession(sessionId: String) = created.firstOrNull { it.id == sessionId }
    override suspend fun createSession(input: PluginCreateSessionInput) =
        PluginSessionSummary("session-${created.size + 1}", input.title, "assistant", "model").also { created += it }
    override suspend fun updateSession(sessionId: String, input: PluginUpdateSessionInput) = created.first { it.id == sessionId }
    override suspend fun deleteSession(sessionId: String) = created.removeIf { it.id == sessionId }
    override suspend fun listAssistants() = listOf(PluginAssistantSummary("assistant", "Fixture"))
    override suspend fun getAssistant(assistantId: String) = listAssistants().first()
    override suspend fun getDefaultAssistant() = listAssistants().first()
    override suspend fun getAssistantConfig(assistantId: String) = PluginAssistantConfigSummary(chatModelId = "model")
    override suspend fun createAssistant(input: PluginCreateAssistantInput) = PluginAssistantSummary("assistant", input.name)
    override suspend fun updateAssistant(assistantId: String, input: PluginUpdateAssistantInput) = getDefaultAssistant()
    override suspend fun deleteAssistant(assistantId: String) = true
    override suspend fun listModels() = listOf(PluginModelSummary("model", "Fixture", "provider"))
    override suspend fun getDefaultModel() = listModels().first()
    override suspend fun listMessages(sessionId: String, limit: Int, role: String?) = emptyList<PluginMessageSummary>()
    override suspend fun getMessage(sessionId: String, messageId: String): PluginMessageSummary? = null
    override suspend fun appendMessage(sessionId: String, input: PluginAppendMessageInput) =
        PluginMessageSummary("message", sessionId, input.role, input.text)
    override suspend fun deleteMessage(sessionId: String, messageId: String) = true
    override suspend fun sendAgentMessage(pluginId: String, sessionId: String, input: PluginAgentSendInput): PluginAgentSendResult {
        val runId = "run-${sent.size + 1}"
        sent += Sent(runId, sessionId, input)
        return PluginAgentSendResult(runId, sessionId)
    }
    override suspend fun stopAgent(sessionId: String) = true
    override suspend fun agentStatus(sessionId: String) = PluginAgentStatus(false)
}
