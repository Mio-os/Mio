package com.mine.mio.core.tools.local

import com.mine.mio.core.model.generation.ImageCreationSource
import com.mine.mio.core.model.generation.ImageCreationMode
import com.mine.mio.core.model.generation.ImageCreationOrigin
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.generation.AdvancedImageGenerationService
import com.mine.mio.core.domain.generation.ImageConfigurationError
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.resolveSessionRuntime
import com.mine.mio.core.domain.tool.*
import com.mine.mio.core.domain.generation.receipt
import com.mine.mio.core.model.*
import com.mine.mio.core.model.generation.AdvancedImageProfile
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

class AdvancedImageGenTool(private val selection: ChatSelection, private val assistants: AssistantRepository,
    private val sessions: SessionRepository, private val service: AdvancedImageGenerationService,
    private val media: MediaRepository, private val jobs: com.mine.mio.core.domain.generation.ComfyImageJobs? = null,
    private val attachments: ComfyAttachments? = null, private val mediaJobs: MediaJobProvider? = null) : Tool {
    override val definition = ToolDefinition(
        name = "generate_image_advanced", description = "使用当前运行绑定的高级图片配置生成并展示图片；可覆盖宽高比，支持 background=true 转后台作业。",
        source = ToolSource.LOCAL, group = ADVANCED_IMAGE_TOOL_ID,
        inputSchema = buildJsonObject {
            put("type", "object"); put("additionalProperties", false)
            putJsonObject("properties") {
                putJsonObject("prompt") { put("type", "string") }
                putJsonObject("aspect_ratio") {
                    put("type", "string"); putJsonArray("enum") { AdvancedImageProfile.ratios.forEach { add(it) } }
                }
                putJsonObject("background") { put("type", "boolean") }
                putJsonObject("notify") { put("type", "boolean") }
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
        val background = (arguments["background"] as? JsonPrimitive)?.content?.equals("true", ignoreCase = true) == true
        val notify = (arguments["notify"] as? JsonPrimitive)?.content?.let {
            !it.equals("false", ignoreCase = true)
        } ?: !call.context.silentBackgroundJobs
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
                mediaJobs?.trackSessionTask(record.id, call.context, notify)
                return ToolResultContent(record.receipt(),images=listOfNotNull(record.image))
            }
            if (arguments.keys.any { it !in setOf("prompt", "aspect_ratio", "background", "notify") } || prompt.isEmpty() ||
                ("aspect_ratio" in arguments && ratio !in AdvancedImageProfile.ratios)) {
                return ToolResultContent("❌ 高级生图参数无效，请检查 prompt 和 aspect_ratio。", isError = true)
            }
            suspend fun runOnce(): ToolResultContent = try {
                service.generate(binding, prompt, ratio) { bytes ->
                    val stored = media.publishCreation(bytes, ImageCreationSource(ImageCreationMode.ADVANCED,
                        binding, ImageCreationOrigin.TOOLCALL, prompt, call.sessionId.takeIf { it.isNotBlank() }))
                    ReadImageTool.registerGeneratedArtifact(stored.reference, stored.file)
                    ToolResultContent("✅ 高级图片已生成（引用：${stored.reference}）。", images = listOf(stored.reference))
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: IllegalArgumentException) { ToolResultContent(e.message.orEmpty(), isError = true) }
            catch (failure: ImageConfigurationError) { ToolResultContent("❌ ${failure.message}", isError = true) }
            catch (_: Exception) { ToolResultContent("❌ 高级图片生成失败，请检查连接、模型和返回图片。", isError = true) }
            if (background && mediaJobs != null) {
                val jobId = mediaJobs.startImageJob(prompt, call.sessionId, call.context, notify, ::runOnce)
                val tail = if (notify) "完成后将自动回流产物引用到本会话。" else "已设为静默（不自动回流），可用 job_list / job_output 查看。"
                return ToolResultContent("已转入后台高级生图作业 job_id=$jobId。$tail")
            }
            runOnce()
        } catch (cancel: CancellationException) { throw cancel }
        catch (e: IllegalArgumentException) { ToolResultContent(e.message.orEmpty(),isError=true) }
        catch (failure: ImageConfigurationError) { ToolResultContent("❌ ${failure.message}", isError = true) }
        catch (failure: Exception) { ToolResultContent("❌ 高级图片生成失败，请检查连接、模型和返回图片。", isError = true) }
    }
}
