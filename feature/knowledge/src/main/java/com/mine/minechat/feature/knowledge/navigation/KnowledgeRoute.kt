package com.mine.minechat.feature.knowledge.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 知识库列表页路由
@Serializable
data object KnowledgeRoute : NavKey

// 知识库详情页路由，kbId = 知识库 id
@Serializable
data class KnowledgeDetailRoute(val kbId: String) : NavKey

@Serializable
data class KnowledgeDocumentRoute(val docId: String, val name: String) : NavKey
