package com.mine.minechat.feature.globalconfig

import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.chatSelectable

// 全局配置页状态：全局种子（config_snapshot 的 GLOBAL 行）+ 各类绑定候选清单。
// 种子只决定新建助手的出厂长相；名字一律读时求值，查不到即显示未绑定。
data class GlobalConfigUiState(
    val config: SessionConfig = SessionConfig(),
    val presets: List<TavernPreset> = emptyList(),
    val worldBooks: List<WorldBook> = emptyList(),
    val regexScripts: List<RegexScript> = emptyList(),
    val knowledgeBases: List<KnowledgeBase> = emptyList(),
    val workEnvs: List<WorkEnv> = emptyList(),
    val models: List<ModelInfo> = emptyList(),
) {
    // 压缩模型候选（只留 CHAT）。
    val chatModels: List<ModelInfo> get() = models.chatSelectable()

    // 生图模型候选（只留 IMAGE）。
    val imageModels: List<ModelInfo> get() = models.filter { it.type == ModelType.IMAGE }

    val compressModelName: String? get() = models.firstOrNull { it.id == config.compressModelId }?.displayName

    // 全局默认聊天模型名（查不到 = 未选择）。
    val chatModelName: String? get() = models.firstOrNull { it.id == config.chatModelId }?.displayName

    val imageModelName: String? get() = models.firstOrNull { it.id == config.imageModelId }?.displayName

    // 全局记忆整理模型名（查不到 = 未选择，回退会话模型）。
    val memoryModelName: String? get() = models.firstOrNull { it.id == config.memoryModelId }?.displayName

    // 自动记忆全局默认（null = 出厂默认开）。
    val memoryAuto: Boolean get() = config.memoryAuto ?: true

    // 预设永远有一份：空绑定回退到内置默认预设，解析不到则 null。
    val presetName: String?
        get() = presets.firstOrNull { it.id == config.presetId }?.name
            ?: presets.firstOrNull { it.id == com.mine.minechat.core.model.BUILTIN_PRESET_ID }?.name

    // 世界书绑定（全 App 1:1：取引用列表首元素）。
    val worldBookName: String?
        get() = config.referencedWorldBookIds.firstOrNull()?.let { id ->
            worldBooks.firstOrNull { it.id == id }?.name
        }

    val regexName: String?
        get() = config.referencedRegexScriptIds.firstOrNull()?.let { id ->
            regexScripts.firstOrNull { it.id == id }?.name
        }

    val knowledgeBaseName: String? get() = knowledgeBases.firstOrNull { it.id == config.knowledgeBaseId }?.name

    val workEnvName: String? get() = workEnvs.firstOrNull { it.id == config.workenvId }?.name
}
