package com.mine.minechat.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.designsystem.theme.style.MaterialConfig
import com.mine.minechat.core.designsystem.theme.style.MaterialConfigCodec
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.style.SurfaceSpec
import com.mine.minechat.core.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 材质编辑器 VM（P5）：配置解码态 + 整包持久化（codec 归 designsystem）
class MaterialEditorViewModel(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val config: StateFlow<MaterialConfig> = settingsRepository.materialConfig
        .map { if (it.isBlank()) MaterialConfig() else MaterialConfigCodec.decode(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, MaterialConfig())

    // 全局默认：null = 跟随内置包现状
    fun setGlobal(spec: SurfaceSpec?) = persist { it.copy(global = spec) }

    // 槽位覆盖：spec = null 即移除覆盖（回跟随全局）
    fun setSlotOverride(slot: SurfaceSlot, spec: SurfaceSpec?) = persist {
        val overrides = it.slotOverrides.toMutableMap()
        if (spec == null) overrides.remove(slot.name) else overrides[slot.name] = spec
        it.copy(slotOverrides = overrides)
    }

    fun clearAll() = persist { MaterialConfig() }

    // 持久化前从仓储取最新值（防本地态未就绪时整包覆盖丢配置）
    private fun persist(transform: (MaterialConfig) -> MaterialConfig) {
        viewModelScope.launch {
            val current = settingsRepository.materialConfig.first()
                .let { if (it.isBlank()) MaterialConfig() else MaterialConfigCodec.decode(it) }
            settingsRepository.setMaterialConfig(MaterialConfigCodec.encode(transform(current)))
        }
    }
}
