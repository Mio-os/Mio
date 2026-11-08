package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.plugin.InstalledPlugin
import com.mine.minechat.core.plugin.PluginException
import com.mine.minechat.core.plugin.PluginManager
import com.mine.minechat.core.plugin.StagedPlugin
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 插件分区 VM（D11 工具集合页第三段）：清单流 / zip 暂存导入 / 授权安装 / 启停 / 卸载。
class PluginViewModel(
    private val pluginManager: PluginManager,
    private val catalog: ToolCatalog,
    // IO 调度器可注入（测试落虚拟时钟；缺省真 IO）
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    val plugins: StateFlow<List<InstalledPlugin>> = pluginManager.plugins

    // 暂存待授权包（导入 → 审视 → 用户确认安装，D6 安装门）
    private val _staged = MutableStateFlow<StagedPlugin?>(null)
    val staged: StateFlow<StagedPlugin?> = _staged.asStateFlow()

    // 导入/安装失败的可读文案（弹层展示后清）
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    // zip 导入第一步：解包暂存 + manifest 预检（未落地——等用户在授权弹窗确认）。
    fun importZip(zipBytes: ByteArray) {
        viewModelScope.launch {
            try {
                _staged.value = withContext(io) { pluginManager.stageFromZip(zipBytes) }
            } catch (e: PluginException) {
                _error.value = e.message
            }
        }
    }

    // 授权安装（D6 门的最后一下 = 用户点了确认）：撞现役工具名在安装门内 fail-closed。
    fun confirmInstall() {
        val staged = _staged.value ?: return
        viewModelScope.launch {
            try {
                withContext(io) {
                    pluginManager.installFrom(
                        staged.stagingDir,
                        catalog.all().map { it.definition.name }.toSet(),
                    )
                }
            } catch (e: PluginException) {
                _error.value = e.message
            } finally {
                _staged.value = null
            }
        }
    }

    fun cancelInstall() {
        _staged.value?.stagingDir?.deleteRecursively()
        _staged.value = null
    }

    fun setEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch { withContext(io) { pluginManager.setEnabled(id, enabled) } }
    }

    fun uninstall(id: String) {
        viewModelScope.launch { withContext(io) { pluginManager.uninstall(id) } }
    }

    fun dismissError() {
        _error.value = null
    }
}
