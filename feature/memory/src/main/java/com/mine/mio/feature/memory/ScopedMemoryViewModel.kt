package com.mine.mio.feature.memory

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.MEMORY_PRESET_ID
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryScopeType
import com.mine.mio.core.model.MemoryWriteResult
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.chatSelectable
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// 当前作用域（全局 / 工作区 / 会话）的记忆自动提取配置态。
data class MemoryExtractionSettingsUiState(
    val autoExtract: Boolean = false,
    val modelId: String = "",
    val modelName: String? = null,
    val presetId: String = MEMORY_PRESET_ID,
    val presetName: String? = null,
    val chatModels: List<ModelInfo> = emptyList(),
    val presets: List<TavernPreset> = emptyList(),
)

// 记忆页 VM：scope 参数化单 VM，全局/工作区/会话三薄壳共用，bind 决定当前域。
// bind 切域 = flatMapLatest 重订；文件操作与自动提取配置均使用当前绑定域。
@OptIn(ExperimentalCoroutinesApi::class)
class ScopedMemoryViewModel(
    private val memoryRepo: MemoryRepository,
    private val configRepo: ConfigRepository? = null,
    private val sessionRepo: SessionRepository? = null,
    private val modelRepo: ModelRepository? = null,
    private val presetRepo: PresetRepository? = null,
) : ViewModel() {

    private val scope = MutableStateFlow<MemoryScope?>(null)
    private val configRevision = MutableStateFlow(0)
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    // 两栏页签（0 = 用户画像 / 1 = 综合记忆）
    private val _tab = MutableStateFlow(0)
    val tab: StateFlow<Int> = _tab.asStateFlow()

    // 一次性提示（新建重名 / 写结果 / 异常反馈），UI 消费后清空（声明于 rawFiles 与 init 之前避免初始化顺序竞态）
    private val _message = MutableStateFlow<AppSnackbarNotice?>(null)
    val message: StateFlow<AppSnackbarNotice?> = _message.asStateFlow()

    // 当前绑定域的文件清单（null = 首包尚未返回，用于首帧骨架占位）
    private val rawFiles: StateFlow<List<MemoryFile>?> = scope
        .flatMapLatest { s ->
            if (s == null) flowOf(null)
            else memoryRepo.filesFlow(s).catch { e ->
                MineLog.w(TAG, "读取记忆文件列表失败: $s", e)
                _message.value = AppSnackbarNotice(formatFailure("加载记忆失败", e), AppSnackbarType.Error)
                emit(emptyList())
            }
        }
        .catch { e ->
            MineLog.w(TAG, "记忆文件流异常", e)
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val files: StateFlow<List<MemoryFile>> = rawFiles
        .combine(scope) { list, _ -> list.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 展示序的渲染源（内存镜像）；拖拽/写库中忽略同域旧序回流，防止松手闪回（对齐 ProviderViewModel）
    private val _files = MutableStateFlow<List<MemoryFile>>(emptyList())
    private var dragging = false
    private var pendingReorders = 0
    private var pendingScope: MemoryScope? = null
    private var pendingOrder: Pair<MemoryCategory, List<String>>? = null
    private val reorderLock = Mutex()

    init {
        viewModelScope.launch {
            rawFiles.collect { incoming ->
                if (incoming == null) return@collect
                _loaded.value = true
                val currentScope = scope.value
                if (dragging || (pendingReorders > 0 && pendingScope == currentScope)) return@collect
                val expected = pendingOrder
                if (expected != null && pendingScope == currentScope) {
                    val (cat, expectedNames) = expected
                    val incomingNames = incoming.filter { it.category == cat }
                        .sortedWith(compareBy({ it.sortOrder }, { it.name }))
                        .map { it.name }
                    if (incomingNames == expectedNames || incomingNames.toSet() != expectedNames.toSet()) {
                        pendingOrder = null
                        _files.value = incoming
                    }
                    return@collect
                }
                _files.value = incoming
            }
        }
    }

    // 当前绑定作用域的记忆自动提取配置（全局 / 助手 / 会话同构读写）
    private val scopedConfig: Flow<SessionConfig?> = combine(scope, configRevision) { s, _ -> s }
        .flatMapLatest { s -> observeScopeConfig(s) }

    val extractionSettings: StateFlow<MemoryExtractionSettingsUiState?> = combine(
        scopedConfig.catch { e ->
            MineLog.w(TAG, "读取记忆自动提取配置流失败", e)
            emit(null)
        },
        modelRepo?.models
            ?.onStart { emit(emptyList()) }
            ?.catch { e ->
                MineLog.w(TAG, "读取记忆提取模型列表失败", e)
                emit(emptyList())
            }
            ?: flowOf(emptyList()),
        presetRepo?.presets
            ?.onStart { emit(emptyList()) }
            ?.catch { e ->
                MineLog.w(TAG, "读取记忆提取预设列表失败", e)
                emit(emptyList())
            }
            ?: flowOf(emptyList()),
    ) { config, models, presets ->
        config?.let {
            val chatModels = models.chatSelectable()
            MemoryExtractionSettingsUiState(
                autoExtract = it.memoryAutoExtract,
                modelId = it.memoryExtractModelId,
                modelName = models.firstOrNull { m -> m.id == it.memoryExtractModelId }?.displayName,
                presetId = it.memoryExtractPresetId,
                presetName = presets.firstOrNull { p -> p.id == it.memoryExtractPresetId }?.name,
                chatModels = chatModels,
                presets = presets,
            )
        }
    }.catch { e ->
        MineLog.w(TAG, "聚合记忆自动提取设置失败", e)
        emit(null)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun observeScopeConfig(s: MemoryScope?): Flow<SessionConfig?> = when (s?.type) {
        null -> flowOf(null)
        MemoryScopeType.GLOBAL -> configRepo?.observeGlobal()
            ?.map<SessionConfig, SessionConfig?> { it }
            ?.catch { e ->
                MineLog.w(TAG, "读取全局记忆配置失败", e)
                emit(null)
            }
            ?: flowOf(null)
        MemoryScopeType.WORKSPACE -> flowOf(null)
    }

    fun onAutoExtractToggle(enabled: Boolean) {
        updateScopeConfig { it.copy(memoryAutoExtract = enabled) }
    }

    fun onExtractModelSelect(modelId: String) {
        updateScopeConfig { it.copy(memoryExtractModelId = modelId) }
    }

    fun onExtractPresetSelect(presetId: String) {
        updateScopeConfig { it.copy(memoryExtractPresetId = presetId) }
    }

    private fun updateScopeConfig(transform: (SessionConfig) -> SessionConfig) {
        val s = scope.value ?: return
        viewModelScope.launch {
            try {
                when (s.type) {
                    MemoryScopeType.GLOBAL -> configRepo?.updateGlobal(transform)
                    MemoryScopeType.WORKSPACE -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "更新记忆自动提取配置失败: $s", e)
                _message.value = AppSnackbarNotice(formatFailure("更新配置失败", e), AppSnackbarType.Error)
            }
        }
    }

    // 薄壳唯一接线：绑定域（同值去重，换域重订并清旧域拖拽等待态；已就绪后切域保旧不闪空）
    fun bind(scope: MemoryScope) {
        if (this.scope.value == scope) return
        val firstBind = this.scope.value == null
        dragging = false
        dragOrder.value = null
        pendingOrder = null
        if (firstBind) _loaded.value = false
        this.scope.value = scope
    }

    fun onTabSelect(index: Int) {
        _tab.value = index
    }

    // 新建空文件：当前页签决定栏（tab0 = 用户画像，tab1 = 综合记忆）
    fun createFile(name: String) {
        val s = scope.value ?: return
        val clean = name.trim().replace(Regex("""[\\/:*?"<>|]"""), "")
        if (clean.isEmpty()) {
            _message.value = AppSnackbarNotice("文件名不能为空", AppSnackbarType.Error)
            return
        }
        val category = if (_tab.value == 0) MemoryCategory.PROFILE else MemoryCategory.COMPREHENSIVE
        viewModelScope.launch {
            try {
                when (memoryRepo.getFile(s, category, clean)) {
                    null -> {
                        val content = "---\nname: $clean\ndescription: \naliases: []\n---\n"
                        when (memoryRepo.writeFile(s, category, clean, content, "new")) {
                            is MemoryWriteResult.Success -> Unit
                            is MemoryWriteResult.Conflict -> _message.value = AppSnackbarNotice("已存在同名文件：$clean", AppSnackbarType.Error)
                            is MemoryWriteResult.Rejected -> _message.value = AppSnackbarNotice("写入被拒绝：$clean", AppSnackbarType.Error)
                        }
                    }
                    else -> _message.value = AppSnackbarNotice("已存在同名文件：$clean", AppSnackbarType.Error)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "新建记忆文件失败: $s/$category/$clean", e)
                _message.value = AppSnackbarNotice(formatFailure("新建失败", e), AppSnackbarType.Error)
            }
        }
    }

    fun consumeMessage() {
        _message.value = null
    }

    // 删除记忆文件（列表行三点 → 确认弹窗后到这）：免版本校验直删（UI 语义，对齐编辑页分字段直写）
    fun deleteFile(file: MemoryFile) {
        val s = scope.value ?: return
        viewModelScope.launch {
            try {
                val result = memoryRepo.deleteFile(s, file.category, file.name, null)
                when (result) {
                    is MemoryWriteResult.Success -> _message.value = AppSnackbarNotice("已删除「${file.name}」", AppSnackbarType.Success)
                    is MemoryWriteResult.Conflict -> _message.value = AppSnackbarNotice("文件已不存在，可能刚被删除：${file.name}", AppSnackbarType.Error)
                    is MemoryWriteResult.Rejected -> _message.value = AppSnackbarNotice(result.reason, AppSnackbarType.Error)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "删除记忆文件失败: $s/${file.category}/${file.name}", e)
                _message.value = AppSnackbarNotice(formatFailure("删除失败", e), AppSnackbarType.Error)
            }
        }
    }

    // ---- 注入池：sort_order = 全列列表序（常驻与否都参与）；常驻开关已移入编辑页（2026-11-10），本 VM 不再碰 pinned ----

    // 拖拽中的内存序（null = 跟随仓库流）：拖拽全程只改这里，结束才一次性写库
    private val dragOrder = MutableStateFlow<Pair<MemoryCategory, List<String>>?>(null)

    // 两栏各自的展示列表（UI 唯一消费面）：全列按 sortOrder（同值 name 兜底稳定）——
    // 常驻开关只管进不进注入池，不管前后；拖拽期间叠加 dragOrder 的内存序。
    // 数据按页签可寻址，页签切换动效的两个副本各拿各的。
    val shownByCategory: StateFlow<Map<MemoryCategory, List<MemoryFile>>> =
        combine(_files, dragOrder) { all, dragState ->
            MemoryCategory.entries.associateWith { category ->
                val base = all.filter { it.category == category }.sortedWith(
                    compareBy({ it.sortOrder }, { it.name }),
                )
                val (dragCategory, names) = dragState ?: return@associateWith base
                if (dragCategory != category) return@associateWith base
                val byName = base.associateBy { it.name }
                names.mapNotNull { byName[it] }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    // 拖拽过程换位（仅内存，不落库）；from/to = 当前展示列表下标。
    // 顺序源 = dragOrder 自身（同步累积）：换位永远作用在上一次换位的结果上，
    // 连续换位使用上一步的内存顺序。
    fun onMove(from: Int, to: Int) {
        val category = categoryOfTab(_tab.value)
        val current = dragOrder.value?.takeIf { it.first == category }?.second
            ?: shownByCategory.value[category].orEmpty().map { it.name }
        if (from !in current.indices || to !in current.indices || from == to) return
        dragging = true
        val next = current.toMutableList().apply { add(to, removeAt(from)) }
        dragOrder.value = category to next
    }

    // 拖拽结束：先把终序同步写进 _files 镜像再拆覆盖层，随后串行原子写库；
    // 写完并收到终序回流前屏蔽旧序快照，松手零回跳。
    fun onDragFinished() {
        if (!dragging) return
        dragging = false
        val (category, names) = dragOrder.value ?: return
        val previousFiles = _files.value
        val orderIndex = names.withIndex().associate { (index, name) -> name to index }
        _files.value = previousFiles.map { file ->
            if (file.category != category) file else orderIndex[file.name]?.let { file.copy(sortOrder = it) } ?: file
        }
        dragOrder.value = null
        val s = scope.value ?: return
        pendingScope = s
        pendingOrder = category to names
        pendingReorders++
        viewModelScope.launch {
            try {
                reorderLock.withLock { memoryRepo.reorder(s, category, names) }
            } catch (e: CancellationException) {
                if (pendingScope == s && pendingOrder == category to names) pendingOrder = null
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "保存记忆排序失败: $s/$category", e)
                if (pendingScope == s && pendingOrder == category to names) {
                    pendingOrder = null
                    if (scope.value == s) {
                        _files.value = rawFiles.value ?: previousFiles
                    }
                }
                _message.value = AppSnackbarNotice(formatFailure("排序保存失败", e), AppSnackbarType.Error)
            } finally {
                pendingReorders--
            }
        }
    }

    private fun categoryOfTab(tab: Int): MemoryCategory = memoryCategoryOfTab(tab)

    private fun formatFailure(prefix: String, error: Throwable): String {
        val detail = error.message?.trim().orEmpty()
        return if (detail.isEmpty()) "$prefix，请重试" else "$prefix：$detail"
    }

    private companion object {
        const val TAG = "ScopedMemoryVM"
    }
}

// 页签字号 → 记忆栏的唯一映射（0 = 用户画像 / 1 = 综合记忆）
internal fun memoryCategoryOfTab(tab: Int): MemoryCategory =
    if (tab == 0) MemoryCategory.PROFILE else MemoryCategory.COMPREHENSIVE
