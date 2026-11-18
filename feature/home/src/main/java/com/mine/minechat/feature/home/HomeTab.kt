package com.mine.minechat.feature.home

// home 家族页签：主页与设置双页签，共用一条常驻底栏
internal enum class HomeTab {
    // 主页页签：品牌标题 + 统计面板
    Home,
    Creation,

    // 设置页签：设置内容，由 app 壳经 settingsSlot 注入
    Settings,
}
