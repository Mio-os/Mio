package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.plugin.BrokenPlugin
import com.mine.mio.core.plugin.DevPlugin
import com.mine.mio.core.plugin.InstalledPlugin
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.core.plugin.StagedPlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

    // 确认安装并发守卫：防双击同时触发安装并竞态删掉 stagingDir。
    private val _installing = MutableStateFlow(false)
    val installing: StateFlow<Boolean> = _installing.asStateFlow()
    private var importJob: Job? = null
    private var scanJob: Job? = null

    // zip 导入第一步：解包暂存 + manifest 预检（未落地——等用户在授权弹窗确认）。
    fun importZip(zipBytes: ByteArray) {
        if (_installing.value) return
        importJob?.cancel()
        importJob = viewModelScope.launch {
            try {
                val next = withContext(io) { pluginManager.stageFromZip(zipBytes) }
                val previous = _staged.value
                _staged.value = next
                if (previous != null && !previous.keepSource && previous.stagingDir != next.stagingDir) {
                    try {
                        withContext(io) { pluginManager.cancelStaged(previous) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MineLog.w(TAG, "清理被覆盖的旧暂存插件目录失败: id=${previous.manifest.id}", e)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "导入插件 zip 失败", e)
                _error.value = e.message?.takeIf { it.isNotBlank() } ?: "导入插件失败"
            }
        }
    }

    // 生成区扫描（打开「从工作环境安装」时调）。
    fun scanDevPlugins() {
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            try {
                _devPlugins.value = withContext(io) { pluginManager.scanDevPlugins() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "扫描工作环境插件失败", e)
                _error.value = e.message?.takeIf { it.isNotBlank() } ?: "扫描工作环境插件失败"
            }
        }
    }

    // 生成区候选送审：走同一授权弹窗（keepSource = 装后保留源目录，重装 = 升级）。
    fun stageDev(dev: DevPlugin) {
        _staged.value = StagedPlugin(dev.manifest, dev.dir, keepSource = true, skillNames = dev.skillNames)
    }

    // 授权安装（D6 门的最后一下 = 用户点了确认）：撞现役工具名在安装门内 fail-closed（覆盖升级同名插件会自动排除自身旧工具）。
    fun confirmInstall(confirmHighRisk: Boolean = false) {
        val staged = _staged.value ?: return
        if (!_installing.compareAndSet(false, true)) return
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "安装插件失败: id=${staged.manifest.id}", e)
                _error.value = e.message?.takeIf { it.isNotBlank() } ?: "安装插件失败"
            } finally {
                _staged.value = null
                _installing.value = false
            }
        }
    }

    fun cancelInstall() {
        if (_installing.value) return
        val staged = _staged.value ?: return
        _staged.value = null
        viewModelScope.launch {
            try {
                withContext(io) { pluginManager.cancelStaged(staged) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "清理暂存插件目录失败: id=${staged.manifest.id}", e)
            }
        }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            try {
                withContext(io) { pluginManager.setEnabled(id, enabled) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "切换插件启停失败: id=$id, enabled=$enabled", e)
                _error.value = e.message?.takeIf { it.isNotBlank() } ?: "更新插件状态失败"
            }
        }
    }

    fun uninstall(id: String) {
        viewModelScope.launch {
            try {
                withContext(io) { pluginManager.uninstall(id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "卸载插件失败: id=$id", e)
                _error.value = e.message?.takeIf { it.isNotBlank() } ?: "卸载插件失败"
            }
        }
    }

    fun reportError(message: String) {
        _error.value = message.takeIf { it.isNotBlank() } ?: "导入插件失败"
    }

    fun dismissError() {
        _error.value = null
    }

    private companion object {
        const val TAG = "PluginViewModel"
    }
}
