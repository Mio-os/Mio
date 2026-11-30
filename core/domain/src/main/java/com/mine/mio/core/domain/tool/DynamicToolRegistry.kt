package com.mine.mio.core.domain.tool

import com.mine.mio.core.domain.harness.HarnessDisposable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

// 动态工具注册表：支持模块与声明式插件在运行期热注册/注销单工具或动态工具源，供 ToolCatalogImpl 无缝聚合。
class DynamicToolRegistry {
    private val seq = AtomicLong(0L)
    private val tools = CopyOnWriteArrayList<ToolEntry>()
    private val providers = CopyOnWriteArrayList<ProviderEntry>()

    private data class ToolEntry(val token: Long, val tool: Tool)
    private data class ProviderEntry(val token: Long, val id: String, val provider: () -> List<Tool>)

    fun register(tool: Tool): HarnessDisposable {
        val entry = ToolEntry(seq.incrementAndGet(), tool)
        tools.removeIf { it.tool.definition.name == tool.definition.name }
        tools.add(entry)
        return HarnessDisposable { tools.remove(entry) }
    }

    fun registerProvider(id: String, provider: () -> List<Tool>): HarnessDisposable {
        val entry = ProviderEntry(seq.incrementAndGet(), id, provider)
        providers.removeIf { it.id == id }
        providers.add(entry)
        return HarnessDisposable { providers.remove(entry) }
    }

    fun all(): List<Tool> {
        if (tools.isEmpty() && providers.isEmpty()) return emptyList()
        val seen = LinkedHashMap<String, Tool>()
        for (entry in tools) {
            seen[entry.tool.definition.name] = entry.tool
        }
        for (entry in providers) {
            for (tool in entry.provider()) {
                seen.putIfAbsent(tool.definition.name, tool)
            }
        }
        return seen.values.toList()
    }

    fun findByName(name: String): Tool? {
        tools.firstOrNull { it.tool.definition.name == name }?.let { return it.tool }
        for (entry in providers) {
            entry.provider().firstOrNull { it.definition.name == name }?.let { return it }
        }
        return null
    }
}
