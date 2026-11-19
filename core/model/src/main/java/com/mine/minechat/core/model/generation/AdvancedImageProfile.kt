package com.mine.minechat.core.model.generation

import com.mine.minechat.core.comfy.ComfyWorkflow
import kotlinx.serialization.Serializable
import java.net.URI

@Serializable
data class AdvancedImageProfile(
    val id: String,
    val name: String,
    val baseUrl: String = "",
    val wireId: String,
    val aspectRatio: String = "1:1",
    val protocol: AdvancedImageProtocol = AdvancedImageProtocol.GEMINI,
    val workflow: ComfyWorkflow? = null,
) {
    init {
        require(id.isNotBlank() && name.isNotBlank()) { "配置名称不能为空" }
        require(baseUrl.isEmpty() || validBaseUrl(baseUrl)) { "API 地址须为 HTTP(S) 基础地址，不含账号、查询或片段" }
        require(wireId.isEmpty() || modelName.matches(wireId)) { "请填写不带路径的模型标识" }
        require(aspectRatio in protocol.formats) { "此图片协议不支持宽高比 $aspectRatio" }
    }

    companion object {
        private val modelName = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]*")
        private fun validBaseUrl(value: String) = runCatching { URI(value) }.getOrNull()?.run {
            scheme in listOf("https", "http") && !host.isNullOrEmpty() && rawUserInfo == null &&
                rawQuery == null && rawFragment == null && (port == -1 || port in 1..65535)
        } == true
        val ratios = AdvancedImageProtocol.entries.flatMap { it.formats.keys }.distinct()
    }
}

@Serializable
enum class AdvancedImageProtocol { GEMINI, OPENAI_IMAGES, ARK_SEEDREAM, DASHSCOPE_QWEN_IMAGE, COMFYUI }
