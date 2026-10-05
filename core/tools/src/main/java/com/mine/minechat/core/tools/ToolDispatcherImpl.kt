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
        return try {
            tool.invoke(arguments)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            ToolResultContent("工具执行失败：${e.message}", isError = true)
        }
    }
}