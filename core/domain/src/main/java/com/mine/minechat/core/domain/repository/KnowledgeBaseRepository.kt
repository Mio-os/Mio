package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.KnowledgeBase
import kotlinx.coroutines.flow.Flow

/**
 * 知识库仓库（库 CRUD + 检索配置五项；接口在此，实现在 core:knowledge 模块）。
 * 库与助手是软引用关系（[com.mine.minechat.core.model.Assistant.knowledgeBaseId]）：
 * 删库不级联改助手列，工具检索时查不到即报「未绑定」。
 */
interface KnowledgeBaseRepository {
    val knowledgeBases: Flow<List<KnowledgeBase>>

    suspend fun getById(id: String): KnowledgeBase?

    /** 新增或更新（按 id 覆盖）。 */
    suspend fun upsert(knowledgeBase: KnowledgeBase)

    /** 删库级联删其全部文档与块（knowledge.db 内 FK CASCADE）。 */
    suspend fun delete(id: String)
}
