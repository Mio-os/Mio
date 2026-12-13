package com.mine.mio.core.model

// 特效与布局偏好聚合：头像涌动、消息动画、界面骨相、表面材质包、侧边栏、页面样式与滚动回弹，DataStore 持久化
data class EffectSettings(
    // 消息生成头像涌动：生成期间助手头像轮廓为六瓣花边旋转（默认开）
    val avatarSurge: Boolean = true,
    // 消息生成周期动态动画：生成期间输入区胶囊描边「闪烁→旋转」周期（默认关）
    val messageAnimation: Boolean = false,
    // 全局界面骨相风格包 id（决定圆角/分组几何、骨架形态与 13 槽空间拓扑）
    val styleKitId: String = DEFAULT_STYLE_KIT_ID,
    // 当前激活的表面材质包 id（内置 clean / grain / glass 与自定义包共用单轨 ID）
    val surfacePackId: String = SurfacePackRecipes.DEFAULT_ID,
    // 用户创建的自定义材质包配方列表（与内置包数据结构完全一致）
    val customSurfacePacks: List<SurfacePackRecipe> = emptyList(),
    // 全局页面材质模式（与当前激活材质包的基底类型同步，兼容既有消费方）
    val surfaceStyleMode: SurfaceStyleMode = SurfaceStyleMode.Texture,
    // 侧边栏模式：覆盖（滑入盖住内容）/ 挤压（内容层随抽屉进度缩小右移）
    val sidebarMode: SidebarMode = SidebarMode.Overlay,
    // 公共骨架导航样式：简洁（折叠顶栏，默认）/ 进阶（透明悬浮顶栏）
    val pageLayoutMode: PageLayoutMode = PageLayoutMode.Simple,
    // 滚动回弹（默认关）：开 = 弹性回弹 + 拉伸光效，关 = 硬边界（主题层全局一闸）
    val scrollBounce: Boolean = false,
) {
    fun activeSurfacePack(): SurfacePackRecipe =
        SurfacePackRecipes.resolve(surfacePackId, customSurfacePacks)

    companion object {
        const val DEFAULT_STYLE_KIT_ID = "mio_default"
    }
}
