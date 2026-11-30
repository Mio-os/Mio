package com.mine.mio.core.domain.harness

import com.mine.mio.core.model.log.MineLog
import java.util.LinkedHashMap

// 声明式插件契约：每个内置或平台能力作为独立插件注册，由 requires 声明服务前置依赖、由 config 接收配置。
interface HarnessPlugin<C : Any> {
    val id: String
    val requires: List<ServiceKey<*>> get() = emptyList()
    val defaultConfig: C
    fun apply(ctx: HarnessContext, config: C)
}

// 零配置插件基类：省去样板 defaultConfig = Unit。
abstract class UnitHarnessPlugin(
    override val id: String,
    override val requires: List<ServiceKey<*>> = emptyList(),
) : HarnessPlugin<Unit> {
    override val defaultConfig: Unit = Unit
    final override fun apply(ctx: HarnessContext, config: Unit) = apply(ctx)
    abstract fun apply(ctx: HarnessContext)
}

// 声明式装配清单单条：按 id 开关与配置覆盖。
data class HarnessPluginEntry(
    val id: String,
    val enabled: Boolean = true,
    val config: Any? = null,
)

// 声明式装配清单：决定当前宿主/预设启用哪些插件及各自配置。
data class HarnessManifest(
    val entries: List<HarnessPluginEntry>,
) {
    fun isEnabled(pluginId: String): Boolean =
        entries.firstOrNull { it.id == pluginId }?.enabled == true

    fun withDisabled(vararg pluginIds: String): HarnessManifest {
        val disabled = pluginIds.toSet()
        return copy(entries = entries.map { if (it.id in disabled) it.copy(enabled = false) else it })
    }

    fun withConfig(pluginId: String, config: Any): HarnessManifest =
        copy(entries = entries.map { if (it.id == pluginId) it.copy(config = config) else it })

    fun plusEntry(entry: HarnessPluginEntry): HarnessManifest =
        copy(entries = entries.filterNot { it.id == entry.id } + entry)

    companion object {
        fun ofIds(vararg ids: String): HarnessManifest =
            HarnessManifest(ids.map { HarnessPluginEntry(id = it, enabled = true) })
    }
}

// 可装配插件目录：按 id 索引可用插件（内置、平台与扩展插件共用同一目录抽象）。
class HarnessPluginCatalog(initial: List<HarnessPlugin<*>> = emptyList()) {
    private val map = LinkedHashMap<String, HarnessPlugin<*>>()

    init {
        initial.forEach(::register)
    }

    fun register(plugin: HarnessPlugin<*>): HarnessPluginCatalog = apply {
        map[plugin.id] = plugin
    }

    fun find(id: String): HarnessPlugin<*>? = map[id]

    fun all(): List<HarnessPlugin<*>> = map.values.toList()
}

// 在当前作用域挂载单个插件：自动派生子作用域；存在 requires 时等全部服务就绪后自动激活并在服务撤回时自动回收。
fun <C : Any> HarnessContext.use(
    plugin: HarnessPlugin<C>,
    config: C = plugin.defaultConfig,
): HarnessDisposable {
    val pluginCtx = fork(id = "plugin:${plugin.id}")
    if (plugin.requires.isEmpty()) {
        plugin.apply(pluginCtx, config)
    } else {
        val watcher = services.whenReady(plugin.requires) {
            val activeCtx = pluginCtx.fork(id = "plugin:${plugin.id}:active")
            plugin.apply(activeCtx, config)
            activeCtx
        }
        pluginCtx.effect(watcher)
    }
    return pluginCtx
}

// 按声明式清单批量挂载插件；未知插件 id 记录告警跳过，配置类型不匹配则回落插件默认配置并告警。
fun HarnessContext.mount(
    catalog: HarnessPluginCatalog,
    manifest: HarnessManifest,
): HarnessDisposable {
    val mountCtx = fork(id = "manifest")
    for (entry in manifest.entries) {
        if (!entry.enabled) continue
        val plugin = catalog.find(entry.id)
        if (plugin == null) {
            MineLog.w("HarnessManifest", "Unknown plugin id in manifest: ${entry.id}")
            continue
        }
        mountEntry(mountCtx, plugin, entry.config)
    }
    return mountCtx
}

@Suppress("UNCHECKED_CAST")
private fun <C : Any> mountEntry(
    ctx: HarnessContext,
    plugin: HarnessPlugin<C>,
    rawConfig: Any?,
) {
    val resolved: C = when {
        rawConfig == null -> plugin.defaultConfig
        plugin.defaultConfig::class.isInstance(rawConfig) -> rawConfig as C
        else -> {
            MineLog.w(
                "HarnessManifest",
                "Config type mismatch for plugin ${plugin.id}: expected ${plugin.defaultConfig::class.simpleName}, got ${rawConfig::class.simpleName}; using default",
            )
            plugin.defaultConfig
        }
    }
    ctx.use(plugin, resolved)
}
