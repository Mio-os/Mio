package com.mine.minechat.core.model

/**
 * 特效相关个性化设置的聚合：头像涌动 + 消息过渡动画 + 毛玻璃效果 + 侧边栏模式 + 顶栏布局。
 * 与 [ThemeSettings]（主题）并列，均经 SettingsRepository 落盘到 Preferences DataStore。
 */
data class EffectSettings(
    /** 消息生成头像涌动：生成期间助手头像轮廓为六瓣花边旋转（对齐 MR，默认开） */
    val avatarSurge: Boolean = true,
    /** 消息生成周期动态动画：生成期间输入区胶囊描边「闪烁→旋转」周期（默认关） */
    val messageAnimation: Boolean = false,
    /** 毛玻璃效果（全局一闸）：消息侧全部玻璃（用户/助手气泡、摘要卡、思考块、代码块、details、图片块）
     *  + 输入框（ComposerBar）；原 inputBlur/bubbleBlur 双开关归一，旧 DataStore key 已弃用不读 */
    val glassBlur: Boolean = false,
    /** 侧边栏模式：覆盖（M3 默认滑入盖住内容，对齐 MR）/ 挤压（内容层随抽屉进度缩小右移） */
    val sidebarMode: SidebarMode = SidebarMode.Overlay,
    /**
     * 顶栏布局：简洁（默认）/ 普通，见 [ChatHeaderStyle]。
     * 简洁 = 悬浮 + 左右带底盘圆按钮（底盘吃 [glassBlur]）；普通 = 现行 CenterAlignedTopAppBar。
     */
    val chatHeaderStyle: ChatHeaderStyle = ChatHeaderStyle.Simple,
    /**
     * 滚动回弹（overscroll）：**默认关**（2026-10-29 用户令「感觉太弹了」，与 rikkahub 一致）。
     * 开 = Compose 默认弹性回弹 + Android 12+ 拉伸光效；关 = 滚到头硬边界、到哪停哪。
     * 实现 = 主题层 `LocalOverscrollFactory provides null`（全局一闸，覆盖所有 LazyColumn/verticalScroll）。
     */
    val scrollBounce: Boolean = false,
)