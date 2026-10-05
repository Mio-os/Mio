package com.mine.minechat.core.model

/**
 * 提供商 API 格式（新建弹窗三档）：仅 OpenAI 兼容 / Google / Claude 三种。
 * [defaultBaseUrl] / [defaultPath] 是该类型的默认连接地址与路径（对齐 MR `ProviderSetting`），
 * 新建时按三种格式各回填一份默认值（见 [Provider.DEFAULT_BASE_URLS] / [Provider.DEFAULT_PATHS]），
 * 避免任意格式的地址/路径留空。
 */
enum class ProviderType(val defaultBaseUrl: String, val defaultPath: String) {
    OpenAI("https://api.openai.com/v1", "/chat/completions"),
    Google("https://generativelanguage.googleapis.com/v1beta", "/models"),
    Claude("https://api.anthropic.com/v1", "/messages"),
}

/**
 * 提供商：名称 + API 格式 + 连接配置 + 启用开关。
 *
 * 连接配置按「三种 API 格式」各存一份（[baseUrls] / [paths]），切换格式时不丢各份已填内容；
 * APIKey 三种格式共用一份（一个服务商一般一个 key）。
 * [name] 只是展示与品牌图标匹配键；身份定位一律走 [id]（模型归属 = `ModelInfo.providerId`，不按名查找）。
 */
data class Provider(
    val id: String,
    val name: String,
    val type: ProviderType,
    val baseUrls: Map<ProviderType, String> = emptyMap(),
    val apiKey: String = "",
    val paths: Map<ProviderType, String> = emptyMap(),
    val enabled: Boolean = true,
) {
    /** 某种格式下的 BaseUrl；缺省返回空串（运行时由 network 层按该格式默认值兜底）。 */
    fun baseUrlFor(t: ProviderType): String = baseUrls[t].orEmpty()

    /** 某种格式下的 Path；缺省返回空串。 */
    fun pathFor(t: ProviderType): String = paths[t].orEmpty()

    companion object {
        /** 三种格式各自的默认 BaseUrl（新建/迁移兜底时赋默认值用）。 */
        val DEFAULT_BASE_URLS: Map<ProviderType, String> =
            ProviderType.entries.associateWith { it.defaultBaseUrl }

        /** 三种格式各自的默认 Path（新建/迁移兜底时赋默认值用）。 */
        val DEFAULT_PATHS: Map<ProviderType, String> =
            ProviderType.entries.associateWith { it.defaultPath }
    }
}