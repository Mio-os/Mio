package com.mine.minechat.feature.home

import androidx.compose.ui.unit.dp

// Home 家族 feature 级尺寸（跨文件共享，ui-rules §3.7）

/**
 * 悬浮底栏内容高（不含导航条 inset）。2026-10-19 起底栏悬浮于页签内容之上（内容全出血从栏底
 * 滚过）：页签内容按「此值 + 导航条 inset」垫滚动末端内衬，最后一项才能滚出栏顶之上。
 * ⚠ 改此值必须重算 + 圆心（46dp 锚点 = 栏中心 32 + 上抬 14 = 聊天页双击胶囊中心，见
 * HomeBottomBar 的 plusCenterLift）。
 */
internal val homeBottomBarHeight = 64.dp
