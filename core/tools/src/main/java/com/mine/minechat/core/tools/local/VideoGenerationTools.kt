package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.generation.VideoGenerationService
import com.mine.minechat.core.domain.generation.receipt
import com.mine.minechat.core.domain.generation.VideoTask
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.resolveSessionRuntime
import com.mine.minechat.core.domain.tool.*
import com.mine.minechat.core.model.*
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

fun videoGenerationTools(selection: ChatSelection, assistants: AssistantRepository, sessions: SessionRepository,
    service: VideoGenerationService): List<Tool> = listOf(
    VideoTool("generate_video", "按当前视频配置提交文生视频任务，返回本地任务 ID。", "prompt") { call, prompt ->
        val runtime = resolveSessionRuntime(call.sessionId, selection, sessions, assistants, call.workspaceConfig ?: call.runtimeConfig)
        requireNotNull(runtime) { "无法取得运行配置" }
        val operation = JsonArray(listOf(call.flowTaskId, call.toolScopeId, call.replyId, call.toolRound?.toString(), call.callId?.takeIf(String::isNotBlank)
            ?: UUID.randomUUID().toString()).map { JsonPrimitive(it) }).toString()
        service.submit(runtime.config.videoProfileId, prompt, "session:${call.sessionId}", operation)
    },
    VideoTool("get_video_task", "查询本会话视频任务。已保存的作品返回本地引用。", "task_id") { call, id ->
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
        })

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent = try {
        require(call.sessionId.isNotBlank()) { "视频工具需要会话身份" }
        val value = (arguments[field] as? JsonPrimitive)?.takeIf { it.isString }?.content
        require(arguments.keys == setOf(field) && !value.isNullOrBlank()) { "请填写 $field" }
        val task = execute(call, value)
        ToolResultContent(task.receipt())
    } catch (cancel: CancellationException) { throw cancel }
    catch (e: IllegalArgumentException) { ToolResultContent(e.message.orEmpty(), isError = true) }
    catch (_: Exception) { ToolResultContent("无法读写视频任务", isError = true) }
}
