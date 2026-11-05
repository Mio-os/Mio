package com.mine.minechat.core.model

// 用户档案：用户名/头像/persona，供设置页与消息头部展示，DataStore 持久化
data class UserProfile(
    val name: String = DEFAULT_USER_NAME,
    val avatar: String = "",
    // 用户设定（人设描述），{{persona}} 宏的数据源
    val persona: String = "",
) {
    companion object {
        const val DEFAULT_USER_NAME = "Mine"
    }
}