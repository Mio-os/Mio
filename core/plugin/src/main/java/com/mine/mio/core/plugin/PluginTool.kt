package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolExecutionMode
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

// 插件工具：manifest 声明 → ToolDefinition（source=PLUGIN，group=插件 id，审批默认 ASK——第三方代码每调先过闸）。
// JS 契约：main.js 定义与工具同名的函数（支持 async function 或普通 function），入参 = 解析后的 JSON 参数对象，返回值 = 回炉文本。
class PluginTool(
    private val manifest: PluginManifest,
    private val spec: PluginToolSpec,
    private val script: String,
    private val bridges: Map<String, PluginBridge>,
    private val engine: PluginJsEngine,
    private val timeoutMs: Long = PluginJsEngine.TOOL_TIMEOUT_MS,
) : Tool {

    private val effectiveTimeoutMs: Long = spec.timeoutMs ?: timeoutMs

    override val definition: ToolDefinition = ToolDefinition(
        name = spec.name,
        description = spec.description,
        inputSchema = spec.inputSchema,
        source = ToolSource.PLUGIN,
        group = manifest.id,
        approval = ToolApprovalPolicy.ASK,
        access = when (spec.access) {
            "read" -> ToolAccess.READ
            "change" -> ToolAccess.CHANGE
            else -> ToolAccess.UNKNOWN
        },
        executionMode = when (spec.executionMode) {
            "parallel" -> ToolExecutionMode.PARALLEL
            "sequential" -> ToolExecutionMode.EXCLUSIVE
            else -> ToolExecutionMode.AUTO
        },
        timeoutMs = spec.timeoutMs,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent =
        try {
            val argsLiteral = PluginJsEngine.jsStringLiteral(arguments.toString())
            val result = engine.execute(
                script = script,
                scriptName = "${manifest.id}/${spec.name}.js",
                bridges = bridges,
                preamble = PluginBridges.MIO_BRIDGE_PREAMBLE,
                entryExpression = "${spec.name}(JSON.parse($argsLiteral))",
                timeoutMs = effectiveTimeoutMs,
            )
            ToolResultContent(result ?: "（插件 ${spec.name} 无返回值）")
        } catch (e: CancellationException) {
            throw e
        } catch (e: PluginSandboxException) {
            ToolResultContent("❌ 插件工具 ${spec.name} 执行失败：${e.message}", isError = true)
        }
}
