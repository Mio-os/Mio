package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatChannelPreset
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Modality
import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.PromptVideo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.VideoInputFormat
import com.mine.mio.core.model.VideoInputMode
import com.mine.mio.core.model.resolveVideoInput
import com.mine.mio.core.model.withVideoInputMode
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.URI

class ChatVideoRequestTest {
    @TempDir
    lateinit var files: File

    private fun provider(preset: ChatChannelPreset) =
        Provider("recreated", "任意名称", ProviderType.OpenAI, baseUrl = preset.baseUrl)

    private fun model(wireId: String) = ModelInfo("model-row", wireId, "自定义名", "recreated")

    private fun clip(name: String, bytes: ByteArray): PromptVideo {
        val file = File(files, name).apply { writeBytes(bytes) }
        val path = "/" + file.absolutePath.replace(File.separatorChar, '/').trimStart('/')
        return PromptVideo(URI("file", "", path, null).toASCIIString(), "video/mp4")
    }

    private fun request(provider: Provider, model: ModelInfo, messages: List<PromptMessage>) =
        ChatStreamRequest(
            messages = messages,
            modelId = model.wireId,
            provider = provider,
            inputModalities = model.inputModalities,
            videoInputFormat = provider.resolveVideoInput(model),
        )

    private fun body(format: ChatStreamFormat, request: ChatStreamRequest) =
        Buffer().also { format.buildRequest(request.withImageCapability()).body!!.writeTo(it) }
            .readUtf8().let(streamJson::parseToJsonElement).jsonObject

    @Test
    fun `known endpoints encode one video format without depending on provider identity`() {
        val video = clip("测试 片段.mp4", byteArrayOf(1, 2, 3))
        val messages = listOf(PromptMessage("user", listOf("[视频文件: 片段.mp4]"), videos = listOf(video)))
        val compatible = listOf(
            provider(ChatChannelPreset.DashScope) to model("qwen3-vl-plus"),
            provider(ChatChannelPreset.DashScope).copy(
                baseUrl = "https://workspace.cn-beijing.maas.aliyuncs.com/compatible-mode/v1",
            ) to model("qwen3.8-max"),
            provider(ChatChannelPreset.Ark) to model("doubao-seed-2-1-pro-260915"),
        )
        compatible.forEach { (provider, model) ->
            val root = body(OpenAiStreamFormat, request(provider, model, messages))
            val block = root.getValue("messages").jsonArray.single().jsonObject.getValue("content")
                .jsonArray.last().jsonObject
            assertEquals("video_url", block.getValue("type").jsonPrimitive.content)
            assertEquals("data:video/mp4;base64,AQID", block.getValue("video_url").jsonObject.getValue("url").jsonPrimitive.content)
        }
        val gemini = Provider("g", "Gemini", ProviderType.Google)
        val root = body(GeminiStreamFormat, request(gemini, model("gemini-2.5-flash"), messages))
        val inline = root.getValue("contents").jsonArray.single().jsonObject.getValue("parts")
            .jsonArray.last().jsonObject.getValue("inlineData").jsonObject
        assertEquals("video/mp4", inline.getValue("mimeType").jsonPrimitive.content)
        assertEquals("AQID", inline.getValue("data").jsonPrimitive.content)
    }

    @Test
    fun `manual routing is scoped to endpoint and preserves unsupported defaults`() {
        val ark = provider(ChatChannelPreset.Ark)
        val deployed = model("ep-custom")
        val manual = deployed.withVideoInputMode(ark, VideoInputMode.Enabled)
        val proxy = ark.copy(baseUrl = "https://gateway.example/api/v3")
        assertNull(ark.resolveVideoInput(deployed))
        assertEquals(VideoInputFormat.ChatVideoUrl, ark.resolveVideoInput(manual))
        assertNull(proxy.resolveVideoInput(manual))
        assertNull(ark.copy(path = "/bots/chat/completions").resolveVideoInput(manual))
        assertEquals(VideoInputFormat.ChatVideoUrl, proxy.resolveVideoInput(deployed.withVideoInputMode(proxy, VideoInputMode.Enabled)))
        val official = Provider("official", "OpenAI", ProviderType.OpenAI)
        assertNull(official.resolveVideoInput(deployed.withVideoInputMode(official, VideoInputMode.Enabled)))
        val lookalike = ark.copy(baseUrl = "https://ark.cn-beijing.volces.com.example/api/v3")
        assertNull(lookalike.resolveVideoInput(model("doubao-seed-2-1-pro-260915")))
        assertNull(ark.resolveVideoInput(manual.withVideoInputMode(ark, VideoInputMode.Auto)))
    }

    @Test
    fun `video budget gives latest turn priority and image capability is independent`() {
        val old = clip("old.mp4", ByteArray(4 * 1024 * 1024))
        val latest = clip("latest.mp4", byteArrayOf(1, 2, 3))
        val messages = listOf(
            PromptMessage("user", listOf("old label"), videos = listOf(old)),
            PromptMessage("user", listOf("latest label"), images = listOf(PromptImage("file:///unused.png")), videos = listOf(latest)),
        )
        val ark = provider(ChatChannelPreset.Ark)
        val req = request(ark, model("doubao-seed-2-1-pro-260915"), messages)
        val root = body(OpenAiStreamFormat, req)
        assertTrue(root.toString().contains("old label"))
        assertTrue(root.toString().contains("data:video/mp4;base64,AQID"))
        assertFalse(root.toString().contains("image_url"))
        assertTrue(root.toString().contains("当前模型未启用图片输入"))
        val unknown = req.copy(videoInputFormat = null)
        assertFalse(body(OpenAiStreamFormat, unknown).toString().contains("base64"))
        val imagesAllowed = req.copy(inputModalities = setOf(Modality.IMAGE))
        assertEquals(messages.last().images, imagesAllowed.withImageCapability().messages.last().images)
    }

    @Test
    fun `historical image eviction retains current turn and latest 6 historical images`() {
        val history = (0 until 9).flatMap { i ->
            listOf(
                PromptMessage("user", listOf("turn $i"), images = listOf(PromptImage("file:///h_$i.png"))),
                PromptMessage("assistant", listOf("ack $i")),
            )
        } + PromptMessage(
            "user",
            listOf("current"),
            images = listOf(PromptImage("file:///c1.png"), PromptImage("file:///c2.png")),
        )
        val evicted = history.evictHistoricalImages()
        assertEquals(2, evicted.last().images.size)
        val keptHist = evicted.dropLast(1).flatMap { it.images }.map { it.url }
        assertEquals((3 until 9).map { "file:///h_$it.png" }, keptHist)
        assertTrue(evicted.first().texts.any { it.contains("历史图片已卸载") })
    }
}
