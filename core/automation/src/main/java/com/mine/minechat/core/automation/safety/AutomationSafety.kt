package com.mine.minechat.core.automation.safety

import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 执行轮 denylist：自动化 run 的工具清单剔除任务管理工具，防递归造任务（ZCode 同款权限边界）。
object AutomationDenylist {
    // 任务创建/修改/删除工具——执行轮一律不可见
    val DENIED_TOOL_NAMES = setOf(
        "schedule_create",
        "schedule_update",
        "schedule_delete",
    )

    // 从工具清单中剔除 denylist 命中项
    fun filter(tools: List<Tool>): List<Tool> = tools.filterNot { it.definition.name in DENIED_TOOL_NAMES }
}

// 自暂停工具：执行轮唯一可用的任务控制口——停止条件满足时模型自调，任务即停。
// 每次 run 构建一个实例（taskId 在构造时注入，模型不用传参——防误停别人的任务）。
class AutomationPauseSelfTool(
    private val taskId: String,
    private val repo: AutomationRepository,
) : Tool {

    override val definition = ToolDefinition(
        name = "automation_pause_self",
        description = "暂停当前自动化任务。当任务 prompt 中描述的停止条件已满足时调用此工具；" +
            "调用后任务不再自动触发，可在自动化页面手动重新启用。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject { })
        },
        source = ToolSource.LOCAL,
        group = "automation",
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val task = repo.getById(taskId)
            ?: return ToolResultContent("❌ 任务不存在（可能已被删除）。", isError = true)
        if (!task.enabled) {
            return ToolResultContent("ℹ️ 任务已处于停用状态。")
        }
        repo.upsert(task.copy(enabled = false, updatedAt = System.currentTimeMillis()))
        return ToolResultContent("✅ 已暂停任务「${task.title}」；可在自动化页面重新启用。")
    }
}
