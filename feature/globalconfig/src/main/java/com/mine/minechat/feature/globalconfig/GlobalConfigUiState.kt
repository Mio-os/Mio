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

/**
 * 全局配置页状态：**全局种子**（`config_snapshot` 表 `scope = GLOBAL` 的那一行，`owner_id = ""`）
 * + 五类绑定候选清单（预设 / 全局世界书 / 全局正则 / 知识库 / 工作区 / 模型）。
 *
 * 种子语义（用户 2026-10-26 拍板）：新建助手时 `AssistantRepositoryImpl` 读它一次并物化，
 * 此后各层互不回溯——本页改的是「以后新建的助手长什么样」，**不改已有助手与会话**。
 *
 * 名字解析一律**读时求值**：候选清单里查不到 ⇒ 显示「未绑定/未选择」（死引用不炸、也不静默换默认），
 * 与生成侧「查不到 = 该功能按未绑定处理」同口径。
 */
data class GlobalConfigUiState(
    val config: SessionConfig = SessionConfig(),
    val presets: List<TavernPreset> = emptyList(),
    val worldBooks: List<WorldBook> = emptyList(),
    val regexScripts: List<RegexScript> = emptyList(),
    val knowledgeBases: List<KnowledgeBase> = emptyList(),
    val workEnvs: List<WorkEnv> = emptyList(),
    val models: List<ModelInfo> = emptyList(),
) {
    /** 压缩模型候选（只留 CHAT，与助手页 `chatSelectable` 同一把尺子）。 */
    val chatModels: List<ModelInfo> get() = models.chatSelectable()

    /** 生图模型候选（只留 IMAGE）。 */
    val imageModels: List<ModelInfo> get() = models.filter { it.type == ModelType.IMAGE }

    val compressModelName: String? get() = models.firstOrNull { it.id == config.compressModelId }?.displayName

    /** 全局默认聊天模型名（「模型选择」分区；查不到 = 未选择）。 */
    val chatModelName: String? get() = models.firstOrNull { it.id == config.chatModelId }?.displayName

    val imageModelName: String? get() = models.firstOrNull { it.id == config.imageModelId }?.displayName

    /** 预设永远有一份：空绑定 = 库里那条内置「默认预设」（`BUILTIN_PRESET_ID`），解析不到则 null。 */
    val presetName: String?
        get() = presets.firstOrNull { it.id == config.presetId }?.name
            ?: presets.firstOrNull { it.id == com.mine.minechat.core.model.BUILTIN_PRESET_ID }?.name

    /** 世界书绑定（全 App 1:1：取引用列表首元素；与助手绑定页、聊天注入页同口径）。 */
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
