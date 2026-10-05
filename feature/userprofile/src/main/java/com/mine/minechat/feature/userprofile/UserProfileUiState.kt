package com.mine.minechat.feature.userprofile

/**
 * 用户资料页 UI 状态：名称 / 设定为草稿态（编辑中不落盘，返回时由 VM saveIfDirty 统一冲刷）；
 * 头像即选即落盘（对齐原抽屉 UserBar 行为），经 userProfile 流回流刷新。
 */
data class UserProfileUiState(
    /** 用户名草稿（空名保存时回退默认「Mine」） */
    val name: String = "",
    /** 用户设定草稿（人设描述） */
    val persona: String = "",
    /** 已落盘的用户头像（绝对路径；空 = 回落名称首字符） */
    val avatar: String = "",
    /** 是否已从持久化流完成首次装载（装载前不渲染草稿，避免闪空） */
    val loaded: Boolean = false,
    /** 草稿是否有未保存改动（无改动返回时跳过落盘） */
    val dirty: Boolean = false,
)
