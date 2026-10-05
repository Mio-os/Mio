package com.mine.minechat.core.model

/**
 * 「侧边栏模式」二选一（对应设置·视觉·特效组「侧边栏模式」项）：
 *  - [Overlay]：覆盖式——侧边栏滑入盖在聊天内容上方，内容原地不动（M3 默认、对齐 MR，默认值）；
 *  - [Push]：挤压式——侧边栏把聊天内容推着走，内容层随抽屉手势进度同步缩小 + 右移
 *    （进度驱动、无独立时间轴，拖动跟手、松手随原生 settle 归位）。
 */
enum class SidebarMode { Overlay, Push }
