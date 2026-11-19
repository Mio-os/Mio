package com.mine.minechat.core.model

// 特效设置聚合：头像涌动 + 消息过渡动画 + 毛玻璃 + 侧边栏模式 + 顶栏布局，DataStore 持久化
data class EffectSettings(
    // 消息生成头像涌动：生成期间助手头像轮廓为六瓣花边旋转（默认开）
    val avatarSurge: Boolean = true,
    // 消息生成周期动态动画：生成期间输入区胶囊描边「闪烁→旋转」周期（默认关）
    val messageAnimation: Boolean = false,
    // 毛玻璃效果（全局一闸）：消息侧全部玻璃 + 输入框
    val glassBlur: Boolean = false,
    // 侧边栏模式：覆盖（滑入盖住内容）/ 挤压（内容层随抽屉进度缩小右移）
    val sidebarMode: SidebarMode = SidebarMode.Overlay,
    // 导航栏模式：普通（默认）/ 玻璃（开启液态玻璃折射与高光）
    val navBarMode: NavBarMode = NavBarMode.Normal,
    // 顶栏布局：简洁（默认，悬浮+带底盘圆按钮）/ 普通（CenterAlignedTopAppBar）
    val chatHeaderStyle: ChatHeaderStyle = ChatHeaderStyle.Simple,
    // 滚动回弹（默认关）：开 = 弹性回弹 + 拉伸光效，关 = 硬边界（主题层全局一闸）
    val scrollBounce: Boolean = false,
)
