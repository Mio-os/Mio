package com.mine.minechat.core.tools

import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.model.ToolResultContent
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/** 工具分发实现：name → 查目录 → invoke → 结果（未注册/执行异常兜底为 isError 结果，不向上抛）。 */
class ToolDispatcherImpl(private val catalog: ToolCatalog) : ToolDispatcher {

    override suspend fun dispatch(name: String, arguments: JsonObject): ToolResultContent {
        if (name.isBlank()) return ToolResultContent("failed，本次 tool_call 未返回工具名 name", isError = true)
        val tool = catalog.findByName(name)
            ?: return ToolResultContent("failed，未找到名为 '$name' 的工具", isError = true)
        // ⚠ 不能用 runCatching：它连 CancellationException 一起吞（2026-09-26 性能债务 #1 一并修）。
        // 工具实现里有挂起点，用户点「停止」时取消就是从这里过；吞掉会把它改写成一条工具错误结果、
        // 让本次生成"正常"跑完。顺序敏感：本分支必须排在 Throwable 之前。
        val result = try {
            tool.invoke(arguments)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            ToolResultContent("工具执行失败：${e.message}", isError = true)
        }
        return result.copy(text = capOutput(result.text))
    }

    private companion object {
        /**
         * 出口统一上限（`design/功能/工具循环预算/方案.md` D2）：≈8K token（Codex `tool_output_token_limit`
         * 同口径）。只截文本不改 isError——失败信息同样可能超长，截的是「回传」不是「事实」。
         * per-tool 覆盖口留待真实需求（接口加 outputCapChars 的成本在调用侧，不在本处）。
         */
        const val OUTPUT_CAP_CHARS = 24_000

        fun capOutput(text: String): String =
            if (text.length <= OUTPUT_CAP_CHARS) text
            else text.take(OUTPUT_CAP_CHARS) + "\n\n（输出超 ${OUTPUT_CAP_CHARS / 1000}K 字符已截断；如需完整内容请改用文件重定向或分批读取）"
    }
}