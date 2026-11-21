package com.mine.minechat.feature.skill.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 技能列表页路由
@Serializable
data object SkillRoute : NavKey

// 技能详情页路由（skillName = 技能目录名）
@Serializable
data class SkillDetailRoute(val skillName: String) : NavKey

// 技能文件编辑页路由（relPath 相对技能根，正斜杠分隔）
@Serializable
data class SkillFileEditRoute(val skillName: String, val relPath: String) : NavKey
