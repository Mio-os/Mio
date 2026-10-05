package com.mine.minechat.feature.home.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * 主页（双击聊天输入栏居中胶囊进入；内容区暂空骨架 + 底部导航栏三槽）。
 * 转场（2026-09-21 用户拍板整页缩放；2026-09-22 用户拍板改真换页）：本路由是 nav3 一等路由页
 * （SinglePane，**不再走 OverlayScene 覆盖层**——同一条路由又被当覆盖层渲染正是 2026-09-22 崩溃
 * 「Key HomeRoute was used multiple times」的根因）。缩放/淡入由 app 壳的 HomeZoomPane 按本页
 * 「在场度」（nav3 每内容子转场）演：自胶囊锚点 0.72 长出 + 快速淡入，离场镜像回放；
 * 锚点由 chat 胶囊经 designsystem LocalHomeZoomAnchor 上报（编舞见 app 壳 HomeZoom.kt）。
 */
@Serializable
data object HomeRoute : NavKey
