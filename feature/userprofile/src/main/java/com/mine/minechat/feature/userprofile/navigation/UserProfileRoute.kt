package com.mine.minechat.feature.userprofile.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 用户资料页导航路由；入口 = home 设置页签顶部用户头点击，头像共享元素转场 key 见 UserProfileSharedKeys。
@Serializable
data object UserProfileRoute : NavKey
