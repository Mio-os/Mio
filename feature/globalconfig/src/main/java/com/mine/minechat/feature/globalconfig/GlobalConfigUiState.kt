package com.mine.minechat.feature.globalconfig

import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.RegexGroup
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.chatSelectable

// 全局配置页状态：全局种子（agent_config 的 GLOBAL 行）+ 各类绑定候选清单。
// 种子只决定新建助手的出厂长相；名字一律读时求值，查不到即显示未绑定。
data class GlobalConfigUiState(
    val config: SessionConfig = SessionConfig(),
    val presets: List<TavernPreset> = emptyList(),
    val worldBooks: List<WorldBook> = emptyList(),
    val regexScripts: List<RegexGroup> = emptyList(),
    val knowledgeBases: List<KnowledgeBase> = emptyList(),
    val workEnvs: List<WorkEnv> = emptyList(),
    val advancedProfiles: List<com.mine.minechat.core.model.generation.AdvancedImageProfile> = emptyList(),
    val videoProfiles: List<com.mine.minechat.core.model.generation.VideoProfile> = emptyList(),
    val models: List<ModelInfo> = emptyList(),
    val flows: List<FlowGraph> = emptyList(),
) {
    // 压缩模型候选（只留 CHAT）。
    val chatModels: List<ModelInfo> get() = models.chatSelectable()

    // 生图模型候选（只留 IMAGE）。
    val imageModels: List<ModelInfo> get() = models.filter { it.type == ModelType.IMAGE }

    val compressModelName: String? get() = models.firstOrNull { it.id == config.compressModelId }?.displayName

    // 全局默认聊天模型名（查不到 = 未选择）。
    val chatModelName: String? get() = models.firstOrNull { it.id == config.chatModelId }?.displayName

    val imageModelName: String? get() = models.firstOrNull { it.id == config.imageModelId }?.displayName

    val presetName: String? get() = presets.firstOrNull { it.id == config.presetId }?.name

    val worldBookName: String?
        get() = config.worldBookGroupIds.map { id -> worldBooks.firstOrNull { it.id == id }?.name ?: id }
            .joinToString("、").ifEmpty { null }

    val regexName: String?
        get() = config.regexGroupIds.map { id -> regexScripts.firstOrNull { it.id == id }?.name ?: id }
            .joinToString("、").ifEmpty { null }

    val knowledgeBaseName: String? get() = knowledgeBases.firstOrNull { it.id == config.knowledgeBaseId }?.name

    val workEnvName: String? get() = workEnvs.firstOrNull { it.id == config.workenvId }?.name
}
