package com.mine.minechat.core.tools.local

import com.mine.minechat.core.model.generation.ImageCreationSource
import com.mine.minechat.core.model.generation.ImageCreationMode
import com.mine.minechat.core.model.generation.ImageCreationOrigin
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.generation.AdvancedImageGenerationService
import com.mine.minechat.core.domain.generation.ImageConfigurationError
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.resolveSessionRuntime
import com.mine.minechat.core.domain.tool.*
import com.mine.minechat.core.domain.generation.receipt
import com.mine.minechat.core.model.*
import com.mine.minechat.core.model.generation.AdvancedImageProfile
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

class AdvancedImageGenTool(private val selection: ChatSelection, private val assistants: AssistantRepository,
    private val sessions: SessionRepository, private val service: AdvancedImageGenerationService,
    private val media: MediaRepository, private val jobs: com.mine.minechat.core.domain.generation.ComfyImageJobs? = null,
    private val attachments: ComfyAttachments? = null) : Tool {
    override val definition = ToolDefinition(
        name = "generate_image_advanced", description = "使用当前运行绑定的高级图片配置生成并展示图片；可覆盖宽高比。",
        source = ToolSource.LOCAL, group = ADVANCED_IMAGE_TOOL_ID,
        inputSchema = buildJsonObject {
            put("type", "object"); put("additionalProperties", false)
            putJsonObject("properties") {
                putJsonObject("prompt") { put("type", "string") }
                putJsonObject("aspect_ratio") {
                    put("type", "string"); putJsonArray("enum") { AdvancedImageProfile.ratios.forEach { add(it) } }
                }
            }
            putJsonArray("required") { add("prompt") }
        },
    )

    override suspend fun definitionFor(config: SessionConfig?): ToolDefinition {
        val graph = config?.advancedImageProfileId?.takeIf { it.isNotBlank() }?.let { service.offer(it) } ?: return definition
        return definition.copy(inputSchema=graph.graph.schema(),comfyOffer=graph)
    }

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        fun string(key: String) = (arguments[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val prompt = string("prompt")?.trim().orEmpty()
        val ratio = string("aspect_ratio")
        val runtime = resolveSessionRuntime(call.sessionId.ifBlank { selection.selectedSessionId.value },
            selection, sessions, assistants, call.workspaceConfig ?: call.runtimeConfig)
            ?: return ToolResultContent("❌ 当前运行没有图片配置。", isError = true)
        return try {
            val binding = runtime.config.advancedImageProfileId
            val graph = call.comfyOffer?.graph ?: jobs?.let { service.workflow(binding) }
            if (jobs != null && graph != null) {
                val owner = "session:"+call.sessionId
                val source = ImageCreationSource(ImageCreationMode.ADVANCED,binding,ImageCreationOrigin.TOOLCALL,prompt,call.sessionId)
                val record = jobs.submit(source, attachments?.resolve(graph,arguments,call) ?: arguments, owner, comfyOperation(call), call.comfyOffer)
                return ToolResultContent(record.receipt(),images=listOfNotNull(record.image))
            }
        if (arguments.keys.any { it != "prompt" && it != "aspect_ratio" } || prompt.isEmpty() ||
            ("aspect_ratio" in arguments && ratio !in AdvancedImageProfile.ratios)) {
            return ToolResultContent("❌ 高级生图参数无效，请检查 prompt 和 aspect_ratio。", isError = true)
        }
            service.generate(runtime.config.advancedImageProfileId, prompt, ratio) { bytes ->
                val stored = media.publishCreation(bytes, ImageCreationSource(ImageCreationMode.ADVANCED,
                    runtime.config.advancedImageProfileId, ImageCreationOrigin.TOOLCALL, prompt, call.sessionId.takeIf { it.isNotBlank() }))
                ToolResultContent("✅ 高级图片已生成。", images = listOf(stored.reference))
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (e: IllegalArgumentException) { ToolResultContent(e.message.orEmpty(),isError=true) }
        catch (failure: ImageConfigurationError) { ToolResultContent("❌ ${failure.message}", isError = true) }
        catch (failure: Exception) { ToolResultContent("❌ 高级图片生成失败，请检查连接、模型和返回图片。", isError = true) }
    }
}
