package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginAgentSendResult
import com.mine.mio.core.domain.tool.PluginAgentStatus
import com.mine.mio.core.domain.tool.PluginAppendMessageInput
import com.mine.mio.core.domain.tool.PluginAsrInput
import com.mine.mio.core.domain.tool.PluginAsrResult
import com.mine.mio.core.domain.tool.PluginAssistantConfigSummary
import com.mine.mio.core.domain.tool.PluginAssistantSummary
import com.mine.mio.core.domain.tool.PluginCreateAssistantInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginMediaApi
import com.mine.mio.core.domain.tool.PluginMediaBase64Dto
import com.mine.mio.core.domain.tool.PluginMediaInfoDto
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginSignalEvents
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginTtsInput
import com.mine.mio.core.domain.tool.PluginTtsResult
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import com.mine.mio.core.domain.tool.PluginVideoBase64Dto
import com.mine.mio.core.domain.tool.PluginVideoInfoDto
import com.mine.mio.core.domain.tool.PluginVoiceApi
import com.mine.mio.core.domain.tool.PluginVoiceProfileSummary
import com.mine.mio.core.model.RunOutputArtifact
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

// 验证打包产物 design/插件样例/telegram_bot.zip (v3.1.0) 全链路闭环：
// 1) on_start 同步命令 → /start 建会话 → 私聊复用 → output.ready 逐批文本+图片/视频成品（含三开关与 URL→本地回落）
// 2) 多模态入站：图片/文本与二进制文件 + 语音/音频内置 ASR 转写与未配置/失败明确占位（不泄露 Token）
class TelegramBotPluginPackageTest {

    private fun locateZip(): File = listOf(
        File("examples/plugins/telegram_bot.zip"),
        File("../../examples/plugins/telegram_bot.zip"),
    ).firstOrNull { it.isFile } ?: error("找不到打包产物 telegram_bot.zip")

    @Test
    fun `telegram_bot v3_1 zip 导入、output_ready 图片视频回发、群聊缓冲与语音转写全绿`() = runBlocking {
        val requests = mutableListOf<PluginHttpRequest>()
        var pollRound = 0
        var failPublicUrlPhoto = false
        val fakeHttp = PluginHttpClient { req ->
            requests += req
            val tail = req.url.substringAfterLast("/")
            if (failPublicUrlPhoto && tail == "sendPhoto" && req.multipart.isEmpty()) {
                return@PluginHttpClient PluginHttpResponse(400, false, body = """{"ok":false,"description":"failed to get HTTP URL content"}""")
            }
            val body = when {
                req.url.contains("/file/bot") && tail == "voice1.ogg" -> "T2dnUwAC"
                req.url.contains("/file/bot") && tail == "clip.mp3" -> "SUQzAw=="
                req.url.contains("/file/bot") && tail == "notes.txt" -> "待办：买牛奶"
                tail == "getMe" -> """{"ok":true,"result":{"id":999,"is_bot":true,"username":"mio_test_bot"}}"""
                tail == "setMyCommands" || tail == "setChatMenuButton" -> """{"ok":true,"result":true}"""
                tail == "getFile" -> when {
                    req.body.orEmpty().contains("photo_hi") -> """{"ok":true,"result":{"file_id":"photo_hi","file_path":"photos/p1.jpg","file_size":1024}}"""
                    req.body.orEmpty().contains("voice_id") -> """{"ok":true,"result":{"file_id":"voice_id","file_path":"voice/voice1.ogg","file_size":512}}"""
                    req.body.orEmpty().contains("audio_id") -> """{"ok":true,"result":{"file_id":"audio_id","file_path":"music/clip.mp3","file_size":1024}}"""
                    req.body.orEmpty().contains("txt_doc") -> """{"ok":true,"result":{"file_id":"txt_doc","file_path":"docs/notes.txt","file_size":18}}"""
                    req.body.orEmpty().contains("pdf_doc") -> """{"ok":true,"result":{"file_id":"pdf_doc","file_path":"docs/report.pdf","file_size":2048}}"""
                    else -> """{"ok":false,"description":"file not found"}"""
                }
                tail == "getUpdates" -> {
                    pollRound++
                    when (pollRound) {
                        1 -> """{"ok":true,"result":[
                            {"update_id":101,"message":{"message_id":1,"chat":{"id":1001,"type":"private"},"from":{"id":7,"first_name":"小明"},"text":"/start"}},
                            {"update_id":102,"message":{"message_id":2,"chat":{"id":1001,"type":"private"},"from":{"id":7,"first_name":"小明"},"text":"你好 Mio"}}
                        ]}"""
                        2 -> """{"ok":true,"result":[
                            {"update_id":103,"message":{"message_id":3,"chat":{"id":1001,"type":"private"},"from":{"id":7,"first_name":"小明"},"text":"/new"}},
                            {"update_id":104,"message":{"message_id":4,"chat":{"id":1001,"type":"private"},"from":{"id":7,"first_name":"小明"},"text":"/stop"}},
                            {"update_id":105,"message":{"message_id":5,"chat":{"id":-2002,"type":"supergroup","title":"测试群"},"from":{"id":8,"first_name":"甲"},"text":"刚才在讨论方案"}},
                            {"update_id":106,"message":{"message_id":6,"chat":{"id":-2002,"type":"supergroup","title":"测试群"},"from":{"id":9,"first_name":"乙"},"text":"@mio_test_bot 总结一下"}}
                        ]}"""
                        3 -> """{"ok":true,"result":[
                            {"update_id":107,"message":{"message_id":7,"chat":{"id":1001,"type":"private"},"from":{"id":7,"first_name":"小明"},"photo":[{"file_id":"photo_lo"},{"file_id":"photo_hi"}]}},
                            {"update_id":108,"message":{"message_id":8,"chat":{"id":1001,"type":"private"},"from":{"id":7,"first_name":"小明"},"voice":{"file_id":"voice_id","duration":3,"mime_type":"audio/ogg"}}},
                            {"update_id":109,"message":{"message_id":9,"chat":{"id":1001,"type":"private"},"from":{"id":7,"first_name":"小明"},"audio":{"file_id":"audio_id","duration":9,"file_name":"clip.mp3","mime_type":"audio/mpeg"}}},
                            {"update_id":110,"message":{"message_id":10,"chat":{"id":1001,"type":"private"},"from":{"id":7,"first_name":"小明"},"document":{"file_id":"txt_doc","file_name":"notes.txt","mime_type":"text/plain","file_size":18}}},
                            {"update_id":111,"message":{"message_id":11,"chat":{"id":1001,"type":"private"},"from":{"id":7,"first_name":"小明"},"document":{"file_id":"pdf_doc","file_name":"report.pdf","mime_type":"application/pdf","file_size":2048}}}
                        ]}"""
                        else -> """{"ok":true,"result":[]}"""
                    }
                }
                tail == "sendMessage" || tail == "sendPhoto" || tail == "sendVideo" -> """{"ok":true,"result":{"message_id":888}}"""
                else -> """{"ok":false,"description":"unknown $tail"}"""
            }
            PluginHttpResponse(status = 200, ok = true, body = body)
        }

        val host = FakeHost()
        val root = Files.createTempDirectory("tg-v31-test").toFile()
        val manager = PluginManager(File(root, "plugins"), httpClient = fakeHttp, hostApiProvider = { host }, jsEngine = NodeTestJsEngine())
        val staged = manager.stageFromZip(locateZip().readBytes(), File(root, "staging"))

        assertEquals("telegram_bot", staged.manifest.id)
        assertEquals("4.0.0", staged.manifest.version)
        assertEquals(9, staged.manifest.settings.size)
        listOf("send_simple_images", "send_advanced_images", "send_videos").forEach { key ->
            val setting = staged.manifest.settings.first { it.key == key }
            assertEquals(PluginSettingType.BOOLEAN, setting.type)
            assertEquals("true", setting.default)
        }
        assertTrue("output.ready" in staged.manifest.runtime!!.events)
        assertTrue("media.read" in staged.manifest.permissions)
        assertTrue("voice" in staged.manifest.permissions)
        assertTrue("messages.read" in staged.manifest.permissions)
        assertEquals(
            setOf("telegram_list_chats", "telegram_send_message", "telegram_send_media", "telegram_send_voice"),
            staged.manifest.tools.map { it.name }.toSet(),
        )
        assertEquals(listOf("telegram_style"), staged.skillNames)

        manager.installFrom(staged.stagingDir, existingToolNames = emptySet(), confirmHighRisk = true)
        manager.setConfigValue("telegram_bot", "bot_token", "123456:FAKE_TOKEN")
        manager.setConfigValue("telegram_bot", "assistant_id", "ast-1")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val runtime = PluginRuntimeBridge(manager, scope)
            runtime.start("telegram_bot")
            assertTrue(requests.any { it.url.endsWith("/setMyCommands") })

            // 第 1 轮：/start 建会话 + 普通消息复用
            runtime.poll("telegram_bot")
            assertEquals(1, host.createdSessions.size)
            val dmSession1 = host.createdSessions[0].id
            assertEquals("你好 Mio", host.sentMessages[0].second.text)

            // output.ready：逐批文本 + R2 图片 + 本地图片（multipart）+ 视频成品（multipart）+ 去重 + turn.ended 不重发
            val beforeSend = requests.size
            runtime.dispatchEvent(
                "telegram_bot",
                PluginRuntimeEvent(
                    type = PluginSignalEvents.OUTPUT_READY,
                    sessionId = dmSession1,
                    runId = "run-1",
                    originRunId = "run-1",
                    outputId = "out-1",
                    text = "给你画好了",
                    artifacts = listOf(
                        RunOutputArtifact("image", "mio-image://v1/r2-a", "generate_image"),
                        RunOutputArtifact("image", "mio-image://v1/local-b", "generate_image_advanced"),
                        RunOutputArtifact("video", "mio-video://v1/vid-1", "generate_video"),
                    ),
                    initiatedBySelf = true,
                ),
            )
            // 同批次重入 + 查询工具重复成品 + turn.ended 汇总均不重复发送
            runtime.dispatchEvent(
                "telegram_bot",
                PluginRuntimeEvent(
                    type = PluginSignalEvents.OUTPUT_READY,
                    sessionId = dmSession1,
                    runId = "run-1",
                    originRunId = "run-1",
                    outputId = "out-2",
                    text = "NO_REPLY",
                    artifacts = listOf(RunOutputArtifact("image", "mio-image://v1/local-b", "get_image_task")),
                    initiatedBySelf = true,
                ),
            )
            runtime.dispatchEvent("telegram_bot", PluginRuntimeEvent(type = PluginSignalEvents.TURN_COMMITTED, sessionId = dmSession1, runId = "run-1", text = "汇总不应重发", initiatedBySelf = true))
            runtime.dispatchEvent("telegram_bot", PluginRuntimeEvent(type = PluginSignalEvents.TURN_ERROR, sessionId = dmSession1, runId = "run-1", error = "尚未选择模型", initiatedBySelf = true))

            val afterEvents = requests.drop(beforeSend)
            val msgCalls = afterEvents.filter { it.url.endsWith("/sendMessage") }
            val photoCalls = afterEvents.filter { it.url.endsWith("/sendPhoto") }
            val videoCalls = afterEvents.filter { it.url.endsWith("/sendVideo") }
            assertEquals(2, msgCalls.size)
            assertTrue(msgCalls[0].body.orEmpty().contains("给你画好了"))
            assertTrue(msgCalls[1].body.orEmpty().contains("尚未选择模型"))
            assertEquals(2, photoCalls.size)
            assertTrue(photoCalls[0].body.orEmpty().contains("https://r2.example.com/a.png"))
            assertTrue(photoCalls[1].multipart.any { it.name == "photo" && it.filename == "mio_image.png" && it.base64 == "iVBORw0KGgo=" })
            assertEquals(1, videoCalls.size)
            assertTrue(videoCalls[0].multipart.any { it.name == "video" && it.filename == "mio_video.mp4" && it.base64 == "AAAA" })

            // 公网 URL 被 Telegram 拉取拒绝时自动回落本地 multipart 上传；关闭视频开关则不发视频
            failPublicUrlPhoto = true
            manager.setConfigValue("telegram_bot", "send_videos", "false")
            val beforeFallback = requests.size
            runtime.dispatchEvent(
                "telegram_bot",
                PluginRuntimeEvent(
                    type = PluginSignalEvents.OUTPUT_READY,
                    sessionId = dmSession1,
                    runId = "run-1",
                    originRunId = "run-1",
                    outputId = "out-3",
                    artifacts = listOf(
                        RunOutputArtifact("image", "mio-image://v1/r2-fallback", "generate_image"),
                        RunOutputArtifact("video", "mio-video://v1/vid-2", "generate_video"),
                    ),
                    initiatedBySelf = true,
                ),
            )
            val fallbackCalls = requests.drop(beforeFallback)
            assertEquals(2, fallbackCalls.count { it.url.endsWith("/sendPhoto") })
            assertTrue(fallbackCalls.last { it.url.endsWith("/sendPhoto") }.multipart.any { it.name == "photo" })
            assertEquals(0, fallbackCalls.count { it.url.endsWith("/sendVideo") })
            failPublicUrlPhoto = false

            // 第 2 轮：/new + /stop + 群聊缓冲
            runtime.poll("telegram_bot")
            assertEquals(3, host.createdSessions.size)
            val dmSession2 = host.createdSessions[1].id
            assertNotEquals(dmSession1, dmSession2)
            assertEquals(listOf(dmSession2), host.stoppedSessions)
            assertTrue(host.sentMessages.last().second.text.contains("刚才在讨论方案"))

            // 第 3 轮：纯图识图 + 语音/音频 ASR + 文本文件内联 + 二进制文件摘要
            val sentBeforeMedia = host.sentMessages.size
            runtime.poll("telegram_bot")
            val mediaMsgs = host.sentMessages.drop(sentBeforeMedia).map { it.second }
            assertEquals(5, mediaMsgs.size)
            assertEquals(listOf("https://api.telegram.org/file/bot123456:FAKE_TOKEN/photos/p1.jpg"), mediaMsgs[0].images)
            assertEquals("", mediaMsgs[0].text)
            assertTrue(mediaMsgs[1].text.contains("[语音转文字（3s）] 今天天气真好"))
            assertTrue(mediaMsgs[2].text.contains("[语音转文字（9s）] 今天天气真好"))
            assertEquals(listOf("voice1.ogg", "clip.mp3"), host.asrInputs.map { it.fileName })
            assertTrue(requests.any { it.url.endsWith("/voice/voice1.ogg") && it.responseType == "base64" })
            assertTrue(mediaMsgs[3].text.contains("[文件内容 · notes.txt]") && mediaMsgs[3].text.contains("待办：买牛奶"))
            assertTrue(mediaMsgs[4].text.contains("[文件 · report.pdf (application/pdf), 2048B]"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `telegram_bot 未配置音频API与转写失败均输出明确占位且不泄露Token`() = runBlocking {
        val requests = mutableListOf<PluginHttpRequest>()
        var pollRound = 0
        val fakeHttp = PluginHttpClient { req ->
            requests += req
            val tail = req.url.substringAfterLast("/")
            val body = when {
                req.url.contains("/file/bot") && tail == "v2.ogg" -> "T2dnUwAC"
                tail == "getMe" -> """{"ok":true,"result":{"id":999,"is_bot":true,"username":"mio_test_bot"}}"""
                tail == "setMyCommands" || tail == "setChatMenuButton" -> """{"ok":true,"result":true}"""
                tail == "getFile" -> """{"ok":true,"result":{"file_id":"v2","file_path":"voice/v2.ogg","file_size":512}}"""
                tail == "getUpdates" -> {
                    pollRound++
                    when (pollRound) {
                        1 -> """{"ok":true,"result":[{"update_id":1,"message":{"message_id":1,"chat":{"id":1001,"type":"private"},"from":{"id":7,"first_name":"小明"},"voice":{"file_id":"v1","duration":4}}}]}"""
                        2 -> """{"ok":true,"result":[{"update_id":2,"message":{"message_id":2,"chat":{"id":1001,"type":"private"},"from":{"id":7,"first_name":"小明"},"voice":{"file_id":"v2","duration":6}}}]}"""
                        else -> """{"ok":true,"result":[]}"""
                    }
                }
                else -> """{"ok":true,"result":{"message_id":1}}"""
            }
            PluginHttpResponse(200, true, body = body)
        }

        val host = FakeHost()
        host.voiceProfiles = emptyList()
        val root = Files.createTempDirectory("tg-asr-placeholder-test").toFile()
        val manager = PluginManager(File(root, "plugins"), httpClient = fakeHttp, hostApiProvider = { host }, jsEngine = NodeTestJsEngine())
        val staged = manager.stageFromZip(locateZip().readBytes(), File(root, "staging"))
        manager.installFrom(staged.stagingDir, emptySet(), confirmHighRisk = true)
        manager.setConfigValue("telegram_bot", "bot_token", "999999:SECRET_TOK")
        manager.setConfigValue("telegram_bot", "assistant_id", "ast-1")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val runtime = PluginRuntimeBridge(manager, scope)
            runtime.start("telegram_bot")

            // 1) 未配置 ASR API：跳过下载，明确占位
            runtime.poll("telegram_bot")
            val firstText = host.sentMessages[0].second.text
            assertTrue(firstText.contains("未解析占位") && firstText.contains("未配置语音转文字（ASR）API"))
            assertFalse(firstText.contains("SECRET_TOK"))
            assertTrue(requests.none { it.url.contains("/file/bot") })

            // 2) 已配置 ASR 但服务商不支持格式抛错：明确占位且脱敏
            host.voiceProfiles = listOf(PluginVoiceProfileSummary("vp1", "Qwen", "asr", enabled = true, ready = true))
            host.asrError = IllegalArgumentException("该协议仅支持 wav / mp3 音频（当前：ogg）")
            runtime.poll("telegram_bot")
            val secondText = host.sentMessages[1].second.text
            assertTrue(secondText.contains("未解析占位") && secondText.contains("仅支持 wav / mp3"))
            assertFalse(secondText.contains("SECRET_TOK"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `telegram_bot 分发ZIP与源码及设备测试ZIP逐文件一致`() {
        val zipFile = locateZip()
        val sources = zipFile.parentFile.resolve("telegram_bot")
        ZipFile(zipFile).use { zip ->
            sources.walkTopDown().filter { it.isFile }.forEach { source ->
                val name = source.relativeTo(sources).invariantSeparatorsPath
                assertArrayEquals(source.readBytes(), zip.getInputStream(zip.getEntry(name)).readBytes(), name)
            }
        }
        val root = zipFile.absoluteFile.parentFile.parentFile.parentFile
        assertArrayEquals(zipFile.readBytes(), root.resolve("platform/android/plugin-android/src/androidTest/assets/telegram_bot.zip").readBytes())
    }

    private class FakeHost : PluginHostApi {
        val createdSessions = mutableListOf<PluginSessionSummary>()
        val sentMessages = mutableListOf<Pair<String, PluginAgentSendInput>>()
        val stoppedSessions = mutableListOf<String>()
        val asrInputs = mutableListOf<PluginAsrInput>()
        var voiceProfiles = listOf(PluginVoiceProfileSummary("vp1", "Whisper", "asr", enabled = true, ready = true))
        var asrError: Throwable? = null
        private var seq = 0

        override val media: PluginMediaApi = object : PluginMediaApi {
            override suspend fun getInfo(reference: String) = PluginMediaInfoDto(reference = reference)
            override suspend fun outboundUrl(reference: String) =
                if (reference.contains("r2-")) "https://r2.example.com/a.png" else null
            override suspend fun toBase64(reference: String) =
                PluginMediaBase64Dto(reference = reference, mime = "image/png", base64 = "iVBORw0KGgo=", sizeBytes = 8, sha256 = "abc")
            override suspend fun getVideoInfo(reference: String) = PluginVideoInfoDto("vid", reference, hasLocal = true)
            override suspend fun videoToBase64(reference: String) =
                PluginVideoBase64Dto(reference = reference, mime = "video/mp4", base64 = "AAAA", sizeBytes = 3)
        }

        override val voice: PluginVoiceApi = object : PluginVoiceApi {
            override suspend fun listProfiles() = voiceProfiles
            override suspend fun synthesize(input: PluginTtsInput) = PluginTtsResult("audio/mpeg", "mp3", "", 0)
            override suspend fun transcribe(input: PluginAsrInput): PluginAsrResult {
                asrInputs += input
                asrError?.let { throw it }
                return PluginAsrResult(text = "今天天气真好")
            }
        }

        override fun log(pluginId: String, level: String, message: String) = Unit
        override suspend fun listSessions(assistantId: String?, limit: Int) = createdSessions.toList()
        override suspend fun getSession(sessionId: String) = createdSessions.firstOrNull { it.id == sessionId }
        override suspend fun createSession(input: PluginCreateSessionInput): PluginSessionSummary {
            seq++
            val s = PluginSessionSummary("sid-$seq", input.title.ifBlank { "会话 $seq" }, input.assistantId ?: "ast-1", "m-default")
            createdSessions += s
            return s
        }
        override suspend fun updateSession(sessionId: String, input: PluginUpdateSessionInput) = createdSessions.first { it.id == sessionId }
        override suspend fun deleteSession(sessionId: String) = createdSessions.removeIf { it.id == sessionId }
        override suspend fun listAssistants() = listOf(PluginAssistantSummary("ast-1", "默认助手"))
        override suspend fun getAssistant(assistantId: String) = listAssistants().firstOrNull { it.id == assistantId }
        override suspend fun getDefaultAssistant() = listAssistants().first()
        override suspend fun getAssistantConfig(assistantId: String) = PluginAssistantConfigSummary(chatModelId = "m-default")
        override suspend fun createAssistant(input: PluginCreateAssistantInput) = PluginAssistantSummary("ast-new", input.name)
        override suspend fun updateAssistant(assistantId: String, input: PluginUpdateAssistantInput) = PluginAssistantSummary(assistantId, input.name ?: "默认助手")
        override suspend fun deleteAssistant(assistantId: String) = true
        override suspend fun listModels() = listOf(PluginModelSummary("m-default", "Model", "p1"))
        override suspend fun getDefaultModel() = listModels().first()
        override suspend fun listMessages(sessionId: String, limit: Int, role: String?) = emptyList<PluginMessageSummary>()
        override suspend fun getMessage(sessionId: String, messageId: String) = null
        override suspend fun appendMessage(sessionId: String, input: PluginAppendMessageInput) = PluginMessageSummary("m1", sessionId, input.role, input.text)
        override suspend fun deleteMessage(sessionId: String, messageId: String) = true
        override suspend fun sendAgentMessage(pluginId: String, sessionId: String, input: PluginAgentSendInput): PluginAgentSendResult {
            sentMessages += sessionId to input
            return PluginAgentSendResult(runId = "run-${sentMessages.size}", sessionId = sessionId)
        }
        override suspend fun stopAgent(sessionId: String): Boolean {
            stoppedSessions += sessionId
            return true
        }
        override suspend fun agentStatus(sessionId: String) = PluginAgentStatus(running = false)
    }
}
