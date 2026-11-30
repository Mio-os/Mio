package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.generation.VideoGenerationService
import com.mine.mio.core.domain.generation.receipt
import com.mine.mio.core.domain.generation.VideoTask
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.resolveSessionRuntime
import com.mine.mio.core.domain.tool.*
import com.mine.mio.core.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

fun videoGenerationTools(selection: ChatSelection, assistants: AssistantRepository, sessions: SessionRepository,
    service: VideoGenerationService, attachments: ComfyAttachments? = null, mediaJobs: MediaJobProvider): List<Tool> = listOf(
    object : ComfyOfferTool {
        override val definition = ToolDefinition(name="generate_video", description="使用本次运行绑定的视频配置生成视频，始终后台执行，提交后返回任务 ID。" +
            MEDIA_BACKGROUND_DESCRIPTION,
            inputSchema=buildJsonObject {
                put("type","object"); put("additionalProperties",false)
                putJsonObject("properties") {
                    putJsonObject("prompt") { put("type","string") }
                    put("notify", mediaNotifySchema())
                }
                putJsonArray("required") { add("prompt") }
            },source=ToolSource.LOCAL,group=VIDEO_TOOL_ID,
            access = ToolAccess.CHANGE,
            timeoutMs = 0L,)
        override suspend fun resolveComfyOffer(config: SessionConfig?) =
            config?.videoProfileId?.takeIf { it.isNotBlank() }?.let { service.offer(it) }
        override suspend fun definitionFor(config: SessionConfig?): ToolDefinition {
            val graph = resolveComfyOffer(config) ?: return definition
            return definition.copy(inputSchema = graph.graph.mediaToolSchema())
        }
        override suspend fun invoke(arguments: JsonObject,call: ToolCallContext): ToolResultContent = try {
            require(call.sessionId.isNotBlank()) { "视频工具需要会话身份" }
            val runtime = requireNotNull(resolveSessionRuntime(call.sessionId,selection,sessions,assistants,call.workspaceConfig ?: call.runtimeConfig))
            val id = runtime.config.videoProfileId
            val prompt = (arguments["prompt"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            val graph = call.comfyOffer?.graph ?: service.workflow(id)
            val notify = arguments.mediaNotify(call.context, graph)
            mediaJobs.awaitInitialSnapshots()
            val task = if (graph != null) {
                val workflowArguments = graph.mediaToolArguments(arguments)
                service.submitBound(id,prompt,"session:"+call.sessionId,comfyOperation(call),attachments?.resolve(graph,workflowArguments,call) ?: workflowArguments,call.comfyOffer)
            } else {
                require(arguments.keys.all { it in setOf("prompt", "notify") } && prompt.isNotBlank()) { "请填写 prompt" }
                service.submit(id,prompt,"session:"+call.sessionId,comfyOperation(call))
            }
            mediaJobs.trackSessionTask(task.id, call.context, notify, definition.name)
            task.resultContent(notify)
        } catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) { ToolResultContent(e.message ?: "无法提交视频任务",isError=true) }
    },
    VideoTool("get_video_task", "查询本会话视频任务，已保存的作品返回本地引用。$MEDIA_QUERY_INSTRUCTION", "task_id") { call, id ->
        requireNotNull(service.find(id, "session:${call.sessionId}")) { "未找到本会话的视频任务" }
    },
)

private class VideoTool(name: String, description: String, private val field: String,
    private val execute: suspend (ToolCallContext, String) -> VideoTask) : Tool {
    override val definition = ToolDefinition(name = name, description = description, source = ToolSource.LOCAL,
        group = VIDEO_TOOL_ID, inputSchema = buildJsonObject {
            put("type", "object")
            put("additionalProperties", false)
            putJsonObject("properties") { putJsonObject(field) { put("type", "string") } }
            putJsonArray("required") { add(field) }
        },
        access = ToolAccess.READ,)

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent = try {
        require(call.sessionId.isNotBlank()) { "视频工具需要会话身份" }
        val value = (arguments[field] as? JsonPrimitive)?.takeIf { it.isString }?.content
        require(arguments.keys == setOf(field) && !value.isNullOrBlank()) { "请填写 $field" }
        val task = execute(call, value)
        task.resultContent()
    } catch (cancel: CancellationException) { throw cancel }
    catch (e: IllegalArgumentException) { ToolResultContent(e.message.orEmpty(), isError = true) }
    catch (_: Exception) { ToolResultContent("无法读写视频任务", isError = true) }
}

private fun VideoTask.resultContent(notify: Boolean? = null) = ToolResultContent(
    mediaTaskReceipt(receipt(), notify), artifacts = listOfNotNull(reference?.let { RunOutputArtifact("video", it, "generate_video") }),
)
