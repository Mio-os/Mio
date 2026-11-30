package com.mine.mio.core.tools

import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolRevealRegistry
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.tools.local.ReadToolOutputTool

// 工具大输出截断与落盘配置：支持经 HarnessManifest.withConfig(TOOL_OUTPUT_SPILL, ...) 覆写阈值。
data class ToolOutputSpillConfig(
    val capChars: Int = ToolOutputSpillHook.OUTPUT_CAP_CHARS,
    val headChars: Int = ToolOutputSpillHook.OUTPUT_HEAD_CHARS,
    val tailChars: Int = ToolOutputSpillHook.OUTPUT_TAIL_CHARS,
)

// 内置工具大输出截断与落盘外置钩子（P2-1B，priority = 900 垫底）：
// 位于插件 tool.after 钩子之后执行，确保外部插件先拿到完整未截断原文做精简/过滤，
// 最终仍超过阈值时再由本钩子落盘至 ToolOutputSpillStore 并自动揭示 read_tool_output。
class ToolOutputSpillHook(
    private val spillStore: ToolOutputSpillStore? = null,
    private val revealRegistry: ToolRevealRegistry? = null,
    private val capChars: Int = OUTPUT_CAP_CHARS,
    private val headChars: Int = OUTPUT_HEAD_CHARS,
    private val tailChars: Int = OUTPUT_TAIL_CHARS,
) : AgentHook {

    constructor(
        config: ToolOutputSpillConfig,
        spillStore: ToolOutputSpillStore? = null,
        revealRegistry: ToolRevealRegistry? = null,
    ) : this(
        spillStore = spillStore,
        revealRegistry = revealRegistry,
        capChars = config.capChars,
        headChars = config.headChars,
        tailChars = config.tailChars,
    )

    override suspend fun onToolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent? {
        if (result.text.length <= capChars) return null
        val omitted = result.text.length - headChars - tailChars
        val spilled = spillStore?.write(call.sessionId, call.name, call.callId, result.text)
        val marker = if (spilled != null) {
            revealRegistry?.reveal(
                call.toolScopeId ?: call.sessionId,
                listOf(ReadToolOutputTool.TOOL_NAME),
            )
            "\n\n[...中段已截断：省略约 $omitted 字符（总计 ${spilled.totalChars} 字符 / ${spilled.totalLines} 行）；" +
                "完整输出已落盘：${spilled.file.absolutePath}（spill_id=${spilled.spillId}），" +
                "可调用 read_tool_output(spill_id=\"${spilled.spillId}\", offset=$headChars, limit=8000) 分段回查...]\n\n"
        } else {
            "\n\n[...中段已截断：省略约 $omitted 字符；如需该段请分批读取或改用文件重定向...]\n\n"
        }
        return result.copy(text = result.text.take(headChars) + marker + result.text.takeLast(tailChars))
    }

    companion object {
        const val HOOK_ID = "builtin.tool_output_spill"
        const val DEFAULT_PRIORITY = 900
        const val OUTPUT_CAP_CHARS = 24_000
        const val OUTPUT_HEAD_CHARS = 20_000
        const val OUTPUT_TAIL_CHARS = 4_000
    }
}
