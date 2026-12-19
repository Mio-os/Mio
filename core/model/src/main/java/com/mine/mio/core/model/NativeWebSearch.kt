package com.mine.mio.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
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
        ProviderType.Google, ProviderType.GeminiInteractions ->
            NativeWebSearch.GEMINI.takeIf { geminiModels.matches(modelId.removePrefix("models/")) }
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

@Serializable(with = NativeSearchReportSerializer::class)
data class NativeSearchReport(
    val channel: NativeWebSearch,
    val used: Boolean,
    val citations: List<WebCitation> = emptyList(),
    val suggestionsHtml: String? = null,
    val error: String? = null,
    val claudeReplay: List<JsonObject> = emptyList(),
    val running: Boolean = false,
    val answer: String = "",
    val queries: List<String> = emptyList(),
) {
    // Google grounding data is presented with the original reply and carries no durable payload.
    fun forStorage(): NativeSearchReport = if (channel == NativeWebSearch.GEMINI) {
        copy(citations = emptyList(), suggestionsHtml = null, answer = "")
    } else this
}

@Serializable
private data class RawWebSource(
    val url: String = "",
    val title: String = "",
    val quote: String? = null,
    val start: Int? = null,
    val end: Int? = null,
)

@Serializable
private data class RawNativeSearchReport(
    val channel: NativeWebSearch? = null,
    val provider: String? = null,
    val used: Boolean? = null,
    val status: String? = null,
    val citations: List<WebCitation> = emptyList(),
    val sources: List<RawWebSource> = emptyList(),
    val suggestionsHtml: String? = null,
    val error: String? = null,
    val claudeReplay: List<JsonObject> = emptyList(),
    val running: Boolean? = null,
    val answer: String = "",
    val queries: List<String> = emptyList(),
    val query: String? = null,
)

internal object NativeSearchReportSerializer : KSerializer<NativeSearchReport> {
    private val delegate = RawNativeSearchReport.serializer()
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(encoder: Encoder, value: NativeSearchReport) {
        delegate.serialize(
            encoder,
            RawNativeSearchReport(
                channel = value.channel,
                used = value.used,
                citations = value.citations,
                suggestionsHtml = value.suggestionsHtml,
                error = value.error,
                claudeReplay = value.claudeReplay,
                running = value.running,
                answer = value.answer,
                queries = value.queries,
            ),
        )
    }

    override fun deserialize(decoder: Decoder): NativeSearchReport {
        val raw = delegate.deserialize(decoder)
        val channel = raw.channel ?: when (raw.provider?.trim()?.lowercase()) {
            "claude", "anthropic" -> NativeWebSearch.CLAUDE
            "gemini", "google" -> NativeWebSearch.GEMINI
            else -> NativeWebSearch.OPENAI
        }
        val mergedCitations = if (raw.citations.isNotEmpty()) {
            raw.citations
        } else {
            raw.sources
                .filter { it.url.isNotBlank() || it.title.isNotBlank() }
                .map { s ->
                    WebCitation(
                        url = s.url,
                        title = s.title.ifBlank { s.url },
                        quote = s.quote,
                        start = s.start,
                        end = s.end,
                    )
                }
        }
        val mergedQueries = if (raw.queries.isNotEmpty()) {
            raw.queries.filter(String::isNotBlank)
        } else {
            listOfNotNull(raw.query?.takeIf(String::isNotBlank))
        }
        val statusLower = raw.status?.trim()?.lowercase().orEmpty()
        val running = raw.running ?: (statusLower == "searching" || statusLower == "running")
        val used = raw.used ?: (running || mergedCitations.isNotEmpty() || mergedQueries.isNotEmpty() || statusLower == "completed")
        return NativeSearchReport(
            channel = channel,
            used = used,
            citations = mergedCitations,
            suggestionsHtml = raw.suggestionsHtml,
            error = raw.error,
            claudeReplay = raw.claudeReplay,
            running = running,
            answer = raw.answer,
            queries = mergedQueries,
        )
    }
}
