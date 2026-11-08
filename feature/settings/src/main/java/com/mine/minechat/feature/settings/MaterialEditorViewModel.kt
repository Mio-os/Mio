package com.mine.minechat.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.designsystem.theme.style.MaterialConfig
import com.mine.minechat.core.designsystem.theme.style.MaterialConfigCodec
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.style.SurfaceSpec
import com.mine.minechat.core.domain.repository.SettingsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 材质编辑器 VM（P5）：本地即时态 = 唯一真相——拖动帧只更新内存（拇指零延迟跟手），
// 落盘 400ms 去抖（一次手势一次磁盘写）；开页水合一次，编辑期不回读（单一编辑面无外部竞态）。
class MaterialEditorViewModel(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _config = MutableStateFlow(MaterialConfig())
    val config: StateFlow<MaterialConfig> = _config.asStateFlow()

    private var persistJob: Job? = null

    init {
        viewModelScope.launch {
            _config.value = settingsRepository.materialConfig.first()
                .takeIf { it.isNotBlank() }?.let(MaterialConfigCodec::decode) ?: MaterialConfig()
        }
    }

    // 全局默认：null = 跟随内置包现状
    fun setGlobal(spec: SurfaceSpec?) = mutate { it.copy(global = spec) }

    // 槽位覆盖：spec = null 即移除覆盖（回跟随全局）
    fun setSlotOverride(slot: SurfaceSlot, spec: SurfaceSpec?) = mutate {
        val overrides = it.slotOverrides.toMutableMap()
        if (spec == null) overrides.remove(slot.name) else overrides[slot.name] = spec
        it.copy(slotOverrides = overrides)
    }

    fun clearAll() = mutate { MaterialConfig() }

    // 内存即时更新 + 去抖落盘：取消在飞定时则重排，静止 400ms 才写盘
    private fun mutate(transform: (MaterialConfig) -> MaterialConfig) {
        _config.update(transform)
        persistJob?.cancel()
        persistJob = viewModelScope.launch {
            delay(PersistDebounceMs)
            settingsRepository.setMaterialConfig(MaterialConfigCodec.encode(_config.value))
        }
    }

    private companion object {
        const val PersistDebounceMs = 400L
    }
}
