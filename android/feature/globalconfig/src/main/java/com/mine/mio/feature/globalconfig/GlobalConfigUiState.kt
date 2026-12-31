package com.mine.mio.feature.globalconfig

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.chatSelectable

// 全局配置页状态：全局种子（agent_config 的 GLOBAL 行）+ 各类绑定候选清单。
// 种子只决定新建助手的出厂长相；名字一律读时求值，查不到即显示未绑定。
data class GlobalConfigUiState(
    val config: SessionConfig = SessionConfig(),
    val assistants: List<Assistant> = emptyList(),
    val presets: List<TavernPreset> = emptyList(),
    val regexScripts: List<RegexGroup> = emptyList(),
    val knowledgeBases: List<KnowledgeBase> = emptyList(),
    val containers: List<Container> = emptyList(),
    val advancedProfiles: List<com.mine.mio.core.model.generation.AdvancedImageProfile> = emptyList(),
    val videoProfiles: List<com.mine.mio.core.model.generation.VideoProfile> = emptyList(),
    val models: List<ModelInfo> = emptyList(),
    val sandboxBackend: String? = null,
    val sandboxReady: Boolean = false,
    val hasSandboxCap: Boolean = true,
    val showLinuxContainer: Boolean = true,
    val loaded: Boolean = true,
) {
    // 压缩模型候选（只留 CHAT）。
    val chatModels: List<ModelInfo> get() = models.chatSelectable()

    // 生图模型候选（只留 IMAGE）。
    val imageModels: List<ModelInfo> get() = models.filter { it.type == ModelType.IMAGE }

    val compressModelName: String? get() = models.firstOrNull { it.id == config.compressModelId }?.displayName

    // 全局默认聊天模型名（查不到 = 未选择）。
    val chatModelName: String? get() = models.firstOrNull { it.id == config.chatModelId }?.displayName

    val assistantName: String? get() = assistants.firstOrNull { it.id == config.defaultAssistantId }?.name

    val effectivePresetId: String get() = config.presetId.ifBlank { BUILTIN_PRESET_ID }

    val presetName: String
        get() = presets.firstOrNull { it.id == effectivePresetId }?.name?.ifBlank { null }
            ?: if (effectivePresetId == BUILTIN_PRESET_ID) "默认预设" else effectivePresetId

    val regexName: String?
        get() = config.regexGroupIds.map { id -> regexScripts.firstOrNull { it.id == id }?.name ?: id }
            .joinToString("、").ifEmpty { null }

    val knowledgeBaseName: String? get() = knowledgeBases.firstOrNull { it.id == config.knowledgeBaseId }?.name

    val containerName: String? get() = containers.firstOrNull { it.id == config.containerId }?.name
}
