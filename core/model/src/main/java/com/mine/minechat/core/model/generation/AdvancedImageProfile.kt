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
    val path: String = "",
) {
    init {
        require(id.isNotBlank() && name.isNotBlank()) { "配置名称不能为空" }
        require(baseUrl.isEmpty() || validBaseUrl(baseUrl)) { "API 地址须为 HTTP(S) 基础地址，不含账号、查询或片段" }
        require(path.isEmpty() || validRequestPath(path)) { "请求路径不含空白、查询或片段" }
        require(wireId.isEmpty() || modelName.matches(wireId)) { "请填写不带路径的模型标识" }
        require(aspectRatio in protocol.formats) { "此图片协议不支持宽高比 $aspectRatio" }
    }

    companion object {
        private val modelName = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]*")
        private fun validBaseUrl(value: String) = runCatching { URI(value) }.getOrNull()?.run {
            scheme in listOf("https", "http") && !host.isNullOrEmpty() && rawUserInfo == null &&
                rawQuery == null && rawFragment == null && (port == -1 || port in 1..65535)
        } == true
        internal fun validRequestPath(value: String): Boolean {
            if (value.any { it.isWhitespace() || it == '?' || it == '#' }) return false
            val sanitized = value.trimStart('/').replace("{model}", "model")
            if (sanitized.isEmpty() || sanitized.split('/').any { it == ".." }) return false
            return runCatching { URI("https://example.test/$sanitized") }.isSuccess
        }
        val ratios = AdvancedImageProtocol.entries.flatMap { it.formats.keys }.distinct()
    }
}

@Serializable
enum class AdvancedImageProtocol { GEMINI, OPENAI_IMAGES, ARK_SEEDREAM, DASHSCOPE_QWEN_IMAGE, COMFYUI }

val AdvancedImageProtocol.defaultPath: String
    get() = when (this) {
        AdvancedImageProtocol.OPENAI_IMAGES -> "/images/generations"
        AdvancedImageProtocol.GEMINI -> "/models/{model}:generateContent"
        AdvancedImageProtocol.ARK_SEEDREAM -> "/images/generations"
        AdvancedImageProtocol.DASHSCOPE_QWEN_IMAGE -> "/services/aigc/multimodal-generation/generation"
        AdvancedImageProtocol.COMFYUI -> "/prompt"
    }

fun AdvancedImageProfile.effectivePath(): String {
    val route = path.ifBlank { protocol.defaultPath }.trimStart('/')
    return if (route.isEmpty()) "" else "/$route"
}
