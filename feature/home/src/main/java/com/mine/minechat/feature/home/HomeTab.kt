package com.mine.minechat.feature.home

/**
 * home 家族页签（2026-09-23 用户拍板「setting 归 home」的第二步）。
 *
 * home 不再是「主页一页」，而是**两个平级页签**：主页与设置。二者共用一条常驻底栏
 * （[com.mine.minechat.feature.home.component.HomeBottomBar]，栏在页签容器里、不参与页签滑动），
 * 切换 = 内容区左右滑动；设置页签**无顶栏**（原「设置」标题 + 返回箭头已按用户明令铲除），
 * 进出的唯一通道就是底栏那两个槽。
 *
 * 页签状态存于 [HomeScreen] 的 `rememberSaveable` ⇒ 进/出两条规则白送，无需额外复位信号：
 * - 进 chat 时 home 被 pop 出栈，`rememberSaveableStateHolderNavEntryDecorator` 随之丢弃其状态
 *   ⇒ 再进 home 是**全新状态 = [Home]**（用户拍板「从 chat 回来一律落主页页签」）；
 * - 推设置子页（预设/世界书/…）时 home **留在栈里**、状态被持有 ⇒ 返回原样恢复 **= [Settings]**
 *   （用户拍板「从哪进就从哪回，进出统一」）。
 */
internal enum class HomeTab {
    /** 主页页签：品牌标题 + 统计面板（[com.mine.minechat.feature.home.component.HomeDashboard]） */
    Home,

    /** 设置页签：设置主页内容，由 app 壳经 `settingsSlot` 注入（feature 间零依赖） */
    Settings,
}