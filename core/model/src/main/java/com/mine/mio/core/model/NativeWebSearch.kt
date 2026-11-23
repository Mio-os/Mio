package com.mine.mio.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
enum class NativeWebSearch(val label: String) {
    OPENAI("OpenAI"), GEMINI("Gemini"), CLAUDE("Claude"),
}

private val openAiModels = Regex("(?:gpt-(?:4\\.1|5(?:\\.[0-9]+)?)(?:-(?:mini|nano|pro))?|gpt-(?:5\\.6|6(?:\\.1)?)-(?:astra|sol|terra|luna)|o3(?:-pro)?)(?:-20\\d\\d-\\d\\d-\\d\\d)?")
private val geminiModels = Regex("gemini-(?:2\\.5-(?:pro|flash(?:-lite)?)|3(?:\\.[0-9]+)?-(?:pro|flash(?:-lite)?)(?:-preview)?|4-(?:carbon|argon|hydrogen))(?:-preview-\\d{2}-\\d{2})?")
private val geminiMultiToolModels = Regex("^gemini-[34](?:\\.|-)", RegexOption.IGNORE_CASE)
private val claudeModels = Regex("claude-(?:(?:opus|sonnet|haiku)-[45](?:-[0-9]+)?|3-7-sonnet|3-5-haiku)(?:-(?:20\\d{6}|latest))?")

fun Provider.nativeWebSearch(modelId: String): NativeWebSearch? {
    if (requestEndpoint() != type.defaultBaseUrl + type.defaultPath) return null
    return when (type) {
        ProviderType.OpenAIResponses -> NativeWebSearch.OPENAI.takeIf { openAiModels.matches(modelId) && modelId != "gpt-5-nano" }
        ProviderType.Google -> NativeWebSearch.GEMINI.takeIf { geminiModels.matches(modelId.removePrefix("models/")) }
        ProviderType.Claude -> NativeWebSearch.CLAUDE.takeIf { claudeModels.matches(modelId) }
        ProviderType.OpenAI -> null
    }
}

// Gemini GenerateContent 仅 3/4 系列支持内置搜索与自定义函数混用（2.5 及之前需维持搜索独占）
fun Provider.nativeWebSearchAllowsTools(modelId: String): Boolean = when (nativeWebSearch(modelId)) {
    null, NativeWebSearch.OPENAI, NativeWebSearch.CLAUDE -> true
    NativeWebSearch.GEMINI -> geminiMultiToolModels.containsMatchIn(modelId.removePrefix("models/"))
}

private const val NATIVE_SEARCH_CAPABILITY = "nativeWebSearch"

val ModelInfo.nativeWebSearchEnabled: Boolean
    get() = capabilities()[NATIVE_SEARCH_CAPABILITY] == JsonPrimitive(true)

fun ModelInfo.withNativeWebSearchEnabled(enabled: Boolean): ModelInfo {
    val updated = capabilities().toMutableMap()
    if (enabled) updated[NATIVE_SEARCH_CAPABILITY] = JsonPrimitive(true)
    else updated.remove(NATIVE_SEARCH_CAPABILITY)
    return copy(capabilityConfig = JsonObject(updated).toString())
}

fun ModelInfo.resolveNativeWebSearch(provider: Provider): NativeWebSearch? =
    if (type == ModelType.CHAT && nativeWebSearchEnabled) provider.nativeWebSearch(wireId) else null

fun ModelInfo.allowsToolsWithNativeWebSearch(provider: Provider): Boolean =
    resolveNativeWebSearch(provider) == null || provider.nativeWebSearchAllowsTools(wireId)

@Serializable
data class WebCitation(
    val url: String,
    val title: String,
    val quote: String? = null,
    val start: Int? = null,
    val end: Int? = null,
)

@Serializable
data class NativeSearchReport(
    val channel: NativeWebSearch,
    val used: Boolean,
    val citations: List<WebCitation> = emptyList(),
    val suggestionsHtml: String? = null,
    val error: String? = null,
    val claudeReplay: List<JsonObject> = emptyList(),
    val running: Boolean = false,
    val answer: String = "",
) {
    // Google grounding data is presented with the original reply and carries no durable payload.
    fun forStorage(): NativeSearchReport = if (channel == NativeWebSearch.GEMINI) {
        copy(citations = emptyList(), suggestionsHtml = null, answer = "")
    } else this
}
