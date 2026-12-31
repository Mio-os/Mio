package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.RegexGroup
import kotlinx.coroutines.flow.Flow

// 全局正则组仓库：GLOBAL 作用域脚本的组织单位，供正则组管理页使用
interface RegexGroupRepository {
    // 全部组（带组内脚本数，按创建时间升序；响应式），组列表页用
    val groupsWithCount: Flow<List<RegexGroup>>

    // 取单个组（scriptCount 实时统计）；不存在返回 null
    suspend fun getById(id: String): RegexGroup?

    // 建组，返回新组 id
    suspend fun create(name: String): String

    // 建组（可选归属助手；null 或空白等同全局组），返回新组 id
    suspend fun create(name: String, ownerAssistantId: String?): String = create(name)

    // 重命名组；组不存在则跳过
    suspend fun rename(id: String, name: String)

    // 删组并级联删除组内全部脚本（同事务）
    suspend fun delete(id: String)
}
