package com.mine.mio.feature.userprofile

// 用户资料页 UI 状态：名称/设定为草稿态，返回时统一冲刷；头像即选即落盘。
data class UserProfileUiState(
    // 用户名草稿（空名保存时回退默认「Mine」）
    val name: String = "",
    // 用户设定草稿（人设描述）
    val persona: String = "",
    // 已落盘的用户头像绝对路径；空 = 回落名称首字符
    val avatar: String = "",
    // VM 内部标记：是否已完成首次装载，区分首装灌满与回流只刷头像
    val loaded: Boolean = false,
    // 草稿是否有未保存改动（无改动返回时跳过落盘）
    val dirty: Boolean = false,
    // 最近一次保存失败的错误提示（非空时顶栏显示「放弃」出口，防断网困死在页面）
    val errorMessage: String? = null,
)
