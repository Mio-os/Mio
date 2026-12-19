package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 提供商 API 格式（通用新建五档）：OpenAI Chat/Responses、Gemini GenerateContent/Interactions 与 Claude；
// 格式创建即定型，改格式只能删除重建
enum class ProviderType(val defaultBaseUrl: String, val defaultPath: String) {
    OpenAI("https://api.openai.com/v1", "/chat/completions"),
    OpenAIResponses("https://api.openai.com/v1", "/responses"),
    Google("https://generativelanguage.googleapis.com/v1beta", "/models"),
    GeminiInteractions("https://generativelanguage.googleapis.com/v1", "/interactions"),
    Claude("https://api.anthropic.com/v1", "/messages");

    companion object {
        // 统一解析存储/输入协议名：精确匹配全部五档（去首尾空白），非法值回退 fallback（默认 OpenAI）
        fun parseOrDefault(raw: String, fallback: ProviderType = OpenAI): ProviderType =
            when (raw.trim()) {
                "OpenAI" -> OpenAI
                "OpenAIResponses" -> OpenAIResponses
                "Google" -> Google
                "GeminiInteractions" -> GeminiInteractions
                "Claude" -> Claude
                else -> fallback
            }
    }
}

// 提供商种类：区分「通用模型提供商」与「语音专用渠道」的唯一判据；必须显式落库，不许用挂了什么模型反推
enum class ProviderKind {
    MODEL,
    VOICE;

    // 该类提供商允许挂载的模型类型（仓库层守卫 + 模型编辑页类型候选共用）
    fun allows(type: ModelType): Boolean = when (this) {
        MODEL -> type == ModelType.CHAT || type == ModelType.EMBEDDING ||
            type == ModelType.IMAGE || type == ModelType.RERANK
        VOICE -> type == ModelType.TTS || type == ModelType.ASR
    }

    // 该类提供商可选的模型类型清单（顺序 = ModelType 声明序）
    fun modelTypes(): List<ModelType> = ModelType.entries.filter { allows(it) }
}

// 提供商：名称 + 种类 + API 格式 + 连接配置 + 启用开关；type 创建后不再切换，身份定位一律走 id
@Serializable
data class Provider(
    val id: String = "",
    val name: String,
    val type: ProviderType,
    val baseUrl: String = "",
    val apiKey: String = "",
    val path: String = "",
    val enabled: Boolean = true,
    val kind: ProviderKind = ProviderKind.MODEL,
    // 思考回传（2026-11-10）：历史轮思考内容是否随请求发回（OpenAI=reasoning_content / Claude=thinking 签名块）
    val thinkingPassback: Boolean = true,
    // 提供商级协议方言覆写 JSON（空串 = 遵循协议默认；前向容错读取，HTTP 写入边界严检）
    val protocolConfig: String = "",
)

fun Provider.requestBaseUrl(): String = baseUrl.trim().ifBlank { type.defaultBaseUrl }.trimEnd('/')

fun Provider.requestPath(): String {
    val route = path.ifBlank { type.defaultPath }.trimStart('/')
    return if (route.isEmpty()) "" else "/$route"
}

fun Provider.requestEndpoint(): String = requestBaseUrl() + requestPath()

fun Provider.supportsRelayedImages(): Boolean =
    (type == ProviderType.OpenAI || type == ProviderType.OpenAIResponses) &&
        requestEndpoint().startsWith("https://", ignoreCase = true)
