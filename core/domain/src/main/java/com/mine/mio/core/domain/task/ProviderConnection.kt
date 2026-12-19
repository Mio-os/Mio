package com.mine.mio.core.domain.task

import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.DialectProfile
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private const val TimeoutMs = 15_000L
private const val MaxTokens = 16

sealed interface ProviderConnectionResult {
    data object MissingModel : ProviderConnectionResult
    data object MissingAddress : ProviderConnectionResult
    data class Timeout(val model: String, val timeoutMs: Long) : ProviderConnectionResult
    data class Connected(val model: String, val elapsedMs: Long) : ProviderConnectionResult
    data class Failed(val reason: String?) : ProviderConnectionResult
}

fun pickTestModel(models: List<ModelInfo>, modelId: String?): ModelInfo? =
    models.firstOrNull { it.type == ModelType.CHAT && it.id == modelId }
        ?: models.firstOrNull { it.type == ModelType.CHAT }

suspend fun ChatStreamRepository.testConnection(
    provider: Provider,
    models: List<ModelInfo>,
    modelId: String?,
): ProviderConnectionResult {
    val model = pickTestModel(models, modelId) ?: return ProviderConnectionResult.MissingModel
    if (provider.baseUrl.isBlank() || provider.path.isBlank()) return ProviderConnectionResult.MissingAddress
    val started = TimeSource.Monotonic.markNow()
    return try {
        val event = withTimeoutOrNull(TimeoutMs) {
            stream(ChatStreamRequest(
                messages = listOf(PromptMessage("user", listOf("ping"))),
                modelId = model.wireId,
                provider = provider,
                maxTokens = MaxTokens,
                resolvedProfile = DialectProfile.resolve(provider, model.capabilityConfig),
            )).first { it is ChatStreamEvent.TextDelta || it is ChatStreamEvent.Done || it is ChatStreamEvent.Failed }
        }
        when (event) {
            null -> ProviderConnectionResult.Timeout(model.displayName, TimeoutMs)
            is ChatStreamEvent.Failed -> ProviderConnectionResult.Failed(event.message)
            else -> ProviderConnectionResult.Connected(model.displayName, started.elapsedNow().inWholeMilliseconds)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: NoSuchElementException) {
        ProviderConnectionResult.Failed("无响应")
    } catch (e: Exception) {
        ProviderConnectionResult.Failed(e.message)
    }
}
