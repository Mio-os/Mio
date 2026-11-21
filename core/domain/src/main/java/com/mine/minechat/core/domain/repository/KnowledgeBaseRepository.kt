package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.KnowledgeBase
import kotlinx.coroutines.flow.Flow

// 知识库仓库：库 CRUD + 检索配置；库与助手软引用，删库不级联改助手（实现在 core:knowledge）
interface KnowledgeBaseRepository {
    val knowledgeBases: Flow<List<KnowledgeBase>>

    suspend fun getById(id: String): KnowledgeBase?

    // 新增或更新（按 id 覆盖）
    suspend fun upsert(knowledgeBase: KnowledgeBase)

    suspend fun create(name: String) {
        require(name.isNotBlank()) { "知识库名称不能为空" }
        upsert(KnowledgeBase(id = java.util.UUID.randomUUID().toString(), name = name.trim(), createdAt = System.currentTimeMillis()))
    }

    // 删库级联删其全部文档与块
    suspend fun delete(id: String)
}
