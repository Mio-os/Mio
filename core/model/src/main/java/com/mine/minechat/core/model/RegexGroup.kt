package com.mine.minechat.core.model

// 全局正则组：仅服务于 GLOBAL 作用域脚本的组织单位（一组 = 一套外挂脚本包；删组级联删组内脚本）
// 助手级/预设级正则天然跟宿主走，不建组；scriptCount = 组内脚本数（仓库 JOIN 填充）
data class RegexGroup(
    val id: String,
    val name: String,
    val scriptCount: Int = 0,
)
