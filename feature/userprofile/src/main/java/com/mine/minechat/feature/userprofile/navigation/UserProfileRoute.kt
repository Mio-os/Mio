package com.mine.minechat.feature.userprofile.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * 用户资料页（头像 / 用户名 / 用户设定，直接编辑、返回即保存）。
 * 入口 = home 设置页签顶部用户头整行点击（2026-09-24 自 chat 抽屉底部迁入；跨 feature
 * 跳转经 app 壳 backStack）。
 * 共享元素转场 key 见 designsystem 的 UserProfileSharedKeys（两端跨 settings ↔ userprofile；
 * 2026-09-25 起只剩头像飞，名称已退出共享）。
 */
@Serializable
data object UserProfileRoute : NavKey
