package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.plugin.BrokenPlugin
import com.mine.mio.core.plugin.DevPlugin
import com.mine.mio.core.plugin.InstalledPlugin
import com.mine.mio.core.plugin.PluginException
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.core.plugin.StagedPlugin
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 插件分区 VM（D11 工具集合页第三段）：清单流 / zip 暂存导入 / 授权安装 / 启停 / 卸载。
class PluginViewModel(
    private val pluginManager: PluginStore,
    private val catalog: ToolCatalog,
    // IO 调度器可注入（测试落虚拟时钟；缺省真 IO）
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    val plugins: StateFlow<List<InstalledPlugin>> = pluginManager.plugins
    val brokenPlugins: StateFlow<List<BrokenPlugin>> = pluginManager.brokenPlugins

    // 暂存待授权包（导入 → 审视 → 用户确认安装，D6 安装门）
    private val _staged = MutableStateFlow<StagedPlugin?>(null)
    val staged: StateFlow<StagedPlugin?> = _staged.asStateFlow()

    // 生成区候选（AI 在工作环境写完的插件；打开安装弹层时扫描）
    private val _devPlugins = MutableStateFlow<List<DevPlugin>>(emptyList())
    val devPlugins: StateFlow<List<DevPlugin>> = _devPlugins.asStateFlow()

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

    // 生成区扫描（打开「从工作环境安装」时调）。
    fun scanDevPlugins() {
        viewModelScope.launch {
            _devPlugins.value = withContext(io) { pluginManager.scanDevPlugins() }
        }
    }

    // 生成区候选送审：走同一授权弹窗（keepSource = 装后保留源目录，重装 = 升级）。
    fun stageDev(dev: DevPlugin) {
        _staged.value = StagedPlugin(dev.manifest, dev.dir, keepSource = true, skillNames = dev.skillNames)
    }

    // 授权安装（D6 门的最后一下 = 用户点了确认）：撞现役工具名在安装门内 fail-closed（覆盖升级同名插件会自动排除自身旧工具）。
    fun confirmInstall(confirmHighRisk: Boolean = false) {
        val staged = _staged.value ?: return
        viewModelScope.launch {
            try {
                withContext(io) {
                    pluginManager.installFrom(
                        staged.stagingDir,
                        catalog.all().map { it.definition.name }.toSet(),
                        removeSource = !staged.keepSource,
                        confirmHighRisk = confirmHighRisk,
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
        val staged = _staged.value
        if (staged != null) {
            pluginManager.cancelStaged(staged)
        }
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
