package com.mine.minechat.feature.knowledge

import com.mine.minechat.core.model.KnowledgeDocument
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType

/** 模型选择弹层类型（嵌入 / 排序共用一张弹层，按类型过滤清单）。 */
enum class KnowledgeModelSheet { EMBEDDING, RERANK }

/** 知识库详情页 UI 状态（文件 TAB + 配置 TAB 共用，[tab] 0=文件 1=配置）。 */
data class KnowledgeDetailUiState(
    val kbId: String = "",
    val name: String = "",
    val tab: Int = 0,
    // 配置五项（方案 §9.4：嵌入模型必选，topK 默认 5、阈值默认 0.5、维度默认空）
    val embeddingModelId: String = "",
    val rerankModelId: String = "",
    val topK: Int = 5,
    val threshold: Float = 0.5f,
    val dimensionsText: String = "",
    // 文件 TAB
    val docs: List<KnowledgeDocument> = emptyList(),
    val staleCount: Int = 0,
    // 模型清单（弹层过滤 + id→显示名解析）
    val allModels: List<ModelInfo> = emptyList(),
    val modelSheet: KnowledgeModelSheet? = null,
) {
    val embeddingModels: List<ModelInfo> get() = allModels.filter { it.type == ModelType.EMBEDDING }
    val rerankModels: List<ModelInfo> get() = allModels.filter { it.type == ModelType.RERANK }
    val embeddingModelName: String? get() = modelName(embeddingModelId)
    val rerankModelName: String? get() = modelName(rerankModelId)

    /** id → 显示名（模型已删/未收录返回 null，UI 回退显示 id）。 */
    fun modelName(id: String): String? = allModels.find { it.id == id }?.name
}
