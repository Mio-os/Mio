package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.JsonObject

// 插件工具：manifest 声明 → ToolDefinition（source=PLUGIN，group=插件 id，审批默认 ASK——第三方代码每调先过闸）。
// JS 契约：main.js 定义与工具同名的函数，入参 = 解析后的 JSON 参数对象，返回值 = 回炉文本。
class PluginTool(
    private val manifest: PluginManifest,
    private val spec: PluginToolSpec,
    private val script: String,
    private val bridges: Map<String, PluginBridge>,
    private val sandbox: PluginSandbox = PluginSandbox(timeoutMs = TOOL_TIMEOUT_MS),
) : Tool {

    override val definition: ToolDefinition = ToolDefinition(
        name = spec.name,
        description = spec.description,
        inputSchema = spec.inputSchema,
        source = ToolSource.PLUGIN,
        group = manifest.id,
        approval = ToolApprovalPolicy.ASK,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent =
        try {
            runInterruptible(Dispatchers.IO) {
                // 参数经桥注入再 JSON.parse，避开直接拼接脚本在 U+2028/U+2029 等字符上的 ES5 语法陷阱。
                val callBridges = bridges + ("__mio_tool_args" to PluginBridge { arguments.toString() })
                val callExpr = "$script\n;${spec.name}(JSON.parse(__mio_tool_args()));"
                val result = sandbox.execute(
                    script = callExpr,
                    scriptName = "${manifest.id}/${spec.name}.js",
                    bridges = callBridges,
                    preamble = PluginBridges.MIO_BRIDGE_PREAMBLE,
                )
                ToolResultContent(result?.toString() ?: "（插件 ${spec.name} 无返回值）")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: PluginSandboxException) {
            ToolResultContent("❌ 插件工具 ${spec.name} 执行失败：${e.message}", isError = true)
        }

    companion object {
        // 单次工具墙钟超时（含网络请求等待）；纯 JS 死循环仍由指令预算秒级掐断。
        const val TOOL_TIMEOUT_MS = 65_000L
    }
}
