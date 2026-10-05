package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.RegexGroup
import kotlinx.coroutines.flow.Flow

/**
 * 全局正则组仓库（仅定义接口，实现在 core/repository）。
 *
 * 组是 GLOBAL 作用域脚本的组织单位（表 `regex_groups`，成员关系走 `regex_scripts.group_id`）；
 * 助手级 / 预设级正则跟宿主走，不建组。删组 = 组内脚本同生共死（实现层事务级联删除）。
 */
interface RegexGroupRepository {
    /** 全部组（带组内脚本数，按创建时间升序；响应式）。组列表页用。 */
    val groupsWithCount: Flow<List<RegexGroup>>

    /** 取单个组（scriptCount 实时统计）；不存在返回 null。组详情页标题用。 */
    suspend fun getById(id: String): RegexGroup?

    /** 建组，返回新组 id。 */
    suspend fun create(name: String): String

    /** 重命名组；组不存在则跳过。 */
    suspend fun rename(id: String, name: String)

    /** 删组并级联删除组内全部脚本（同事务）。 */
    suspend fun delete(id: String)
}
