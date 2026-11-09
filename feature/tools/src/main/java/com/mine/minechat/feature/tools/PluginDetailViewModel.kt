package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.plugin.InstalledPlugin
import com.mine.minechat.core.plugin.PluginManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 插件详情 VM（2026-11-09 复刻）：清单流直通（页内按 id 现取）+ 启停/卸载直达管理器（IO）。
class PluginDetailViewModel(
    private val pluginManager: PluginManager,
    // IO 调度器可注入（测试落虚拟时钟；缺省真 IO——启停/卸载是文件操作）
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    val plugins: StateFlow<List<InstalledPlugin>> = pluginManager.plugins

    fun setEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch { withContext(io) { pluginManager.setEnabled(id, enabled) } }
    }

    fun uninstall(id: String) {
        viewModelScope.launch { withContext(io) { pluginManager.uninstall(id) } }
    }
}
