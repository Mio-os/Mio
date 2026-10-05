package com.mine.minechat.core.model

/**
 * 用户档案：home 设置页签顶部用户头的身份展示（2026-09-24 自聊天页侧边栏底部迁入）+
 * 用户消息头部的名称 / 头像 + 用户设定（persona）。
 * 默认名称「Mine」，头像空 = 回落名称首字符，设定默认空。
 * 经 SettingsRepository 落盘到 Preferences DataStore（settings.preferences_pb）。
 */
data class UserProfile(
    val name: String = DEFAULT_USER_NAME,
    val avatar: String = "",
    /** 用户设定（人设描述，{{persona}} 宏的数据源；空 = 未设置） */
    val persona: String = "",
) {
    companion object {
        const val DEFAULT_USER_NAME = "Mine"
    }
}