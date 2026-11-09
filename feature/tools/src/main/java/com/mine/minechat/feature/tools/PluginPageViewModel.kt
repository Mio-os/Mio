package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.plugin.PluginManager
import com.mine.minechat.core.plugin.PluginManifest
import com.mine.minechat.core.plugin.PluginPageSpec
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 插件页面状态（渲染器消费）：输入值表 + 动作执行中标志。
data class PluginPageUiState(
    val inputs: Map<String, String> = emptyMap(),
    val busy: Boolean = false,
)

// 插件子页面 VM（D10，2026-11-09 改形：每插件一页装载全部声明页面）：
// 输入值收集 + 动作执行（Action Router → PluginManager.runAction）。
class PluginPageViewModel(
    private val pluginManager: PluginManager,
    // IO 调度器可注入（测试落虚拟时钟；缺省真 IO——JS 内可发网络）
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    data class Plugin(val manifest: PluginManifest, val pages: List<PluginPageSpec>)

    private val _plugin = MutableStateFlow<Plugin?>(null)
    val plugin: StateFlow<Plugin?> = _plugin.asStateFlow()

    private val _state = MutableStateFlow(PluginPageUiState())
    val state: StateFlow<PluginPageUiState> = _state.asStateFlow()

    // 动作结果（回填页面底部结果区）。
    private val _result = MutableStateFlow<String?>(null)
    val result: StateFlow<String?> = _result.asStateFlow()

    fun load(pluginId: String) {
        // 缺插件归一为 null（宿主显示占位标题，不留旧插件残影）
        _plugin.value = pluginManager.plugins.value
            .firstOrNull { it.manifest.id == pluginId }
            ?.let { Plugin(it.manifest, it.manifest.pages) }
    }

    fun onInput(inputId: String, value: String) {
        _state.update { it.copy(inputs = it.inputs + (inputId to value)) }
    }

    // Action Router：收集输入值 → JSON 实参 → 插件 JS 函数 → 结果文本（IO 线程跑，JS 内可发网络）。
    fun runAction(pluginId: String, action: String) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            try {
                val args = buildJsonObject {
                    _state.value.inputs.forEach { (k, v) -> put(k, v) }
                }.toString()
                _result.value = withContext(io) { pluginManager.runAction(pluginId, action, args) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }
}
