package com.mine.minechat.core.model

/**
 * 全局正则组：仅服务于 GLOBAL 作用域脚本的组织单位（表 `regex_groups`）。
 *
 * 组是「外挂脚本包」的容器——ST 生态里正则按套分发，一组 = 一套。
 * 助手级（SCOPED）/ 预设级（PRESET）正则天然跟宿主走（ownerAssistantId / presetId
 * 即归属），**不建组**；全局脚本经 [RegexScript.groupId] 归属到组。
 * 删组 = 组内脚本同生共死（仓库层事务级联删除）。
 *
 * [scriptCount] 为组内脚本数（列表统计用，由仓库 JOIN 填充；单取时可为 0）。
 */
data class RegexGroup(
    val id: String,
    val name: String,
    val scriptCount: Int = 0,
)
