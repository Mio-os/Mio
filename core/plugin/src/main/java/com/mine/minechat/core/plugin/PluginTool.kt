package com.mine.minechat.core.plugin

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ToolApprovalPolicy
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

// 插件工具：manifest 声明 → ToolDefinition（source=PLUGIN，group=插件 id，审批默认 ASK——第三方代码每调先过闸）。
// JS 契约：main.js 定义与工具同名的函数，入参 = 调用参数对象（JSON 原文内嵌），返回值 = 回炉文本。
class PluginTool(
    private val manifest: PluginManifest,
    private val spec: PluginToolSpec,
    private val script: String,
    private val bridges: Map<String, PluginBridge>,
    private val sandbox: PluginSandbox = PluginSandbox(),
) : Tool {

    override val definition: ToolDefinition = ToolDefinition(
        name = spec.name,
        description = spec.description,
        inputSchema = spec.inputSchema,
        source = ToolSource.PLUGIN,
        group = manifest.id,
        approval = ToolApprovalPolicy.ASK,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        // 脚本定义在前、调用在后：一次求值完成「装载 + 调用」（脚本小，重装成本可忽略）
        val callExpr = "$script\n;${spec.name}($arguments);"
        try {
            val result = sandbox.execute(callExpr, scriptName = "${manifest.id}/${spec.name}.js", bridges = bridges)
            ToolResultContent(result?.toString() ?: "（插件 ${spec.name} 无返回值）")
        } catch (e: PluginSandboxException) {
            ToolResultContent("❌ 插件工具 ${spec.name} 执行失败：${e.message}", isError = true)
        }
    }
}
