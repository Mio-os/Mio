package com.mine.mio.core.model

// 特效与外观架构偏好聚合：
// - UI 风格本体（styleKitId）+ 各风格声明式微调（tuningByStyleKit）+ 过渡期遗留表面材质（surfaceByStyleKit）；
// - 交互动效与侧边栏偏好（头像涌动 / 消息动画 / 侧边栏模式 / 滚动回弹）。
data class EffectSettings(
    // 消息生成头像涌动：生成期间助手头像轮廓为六瓣花边旋转（默认开）
    val avatarSurge: Boolean = true,
    // 消息生成周期动态动画：生成期间输入区胶囊描边「闪烁→旋转」周期（默认关）
    val messageAnimation: Boolean = false,
    // 全局界面骨相风格 id（默认 mio_floating Mio 原风，内置 M3E / 新拟态 / 液态玻璃等；旧 mio_classic 静默迁移至默认）
    val styleKitId: String = DEFAULT_STYLE_KIT_ID,
    // 各 UI 风格独立记忆的表面材质微调（key = styleKitId，未登记则回落该风格出厂默认材质）
    @Deprecated("Migrating to StylePack tuningByStyleKit in Task A2")
    val surfaceByStyleKit: Map<String, SurfacePackRecipe> = emptyMap(),
    // 侧边栏模式：覆盖（滑入盖住内容）/ 挤压（内容层随抽屉进度缩小右移）
    val sidebarMode: SidebarMode = SidebarMode.Overlay,
    // 滚动回弹（默认关）：开 = 弹性回弹 + 拉伸光效，关 = 硬边界（主题层全局一闸）
    val scrollBounce: Boolean = false,
    // 各 UI 风格独立记忆的声明式微调表（key = styleKitId -> tuningKey -> StyleTuningValue）
    val tuningByStyleKit: Map<String, Map<String, StyleTuningValue>> = emptyMap(),
) {
    /** 当前 UI 风格生效的表面材质配方（优先取本风格记忆值，否则回落该风格默认材质）。 */
    @Deprecated("Migrating to StylePack tuningByStyleKit in Task A2")
    @Suppress("DEPRECATION")
    fun activeSurfacePack(): SurfacePackRecipe {
        val kitId = normalizeStyleKitId(styleKitId)
        return surfaceByStyleKit[kitId]?.normalized("$kitId-surface")
            ?: SurfacePackRecipes.defaultForStyleKit(kitId)
    }

    /** 当前 UI 风格的表面材质是否偏离出厂默认。 */
    @Deprecated("Migrating to StylePack tuningByStyleKit in Task A2")
    @Suppress("DEPRECATION")
    fun isActiveSurfaceCustomized(): Boolean {
        val kitId = normalizeStyleKitId(styleKitId)
        return !activeSurfacePack().isOpticallyEqual(SurfacePackRecipes.defaultForStyleKit(kitId))
    }

    companion object {
        const val DEFAULT_STYLE_KIT_ID = "mio_floating"
        const val FLOATING_STYLE_KIT_ID = "mio_floating"
        const val NEUMORPHISM_STYLE_KIT_ID = "mio_neumorphism"
        const val LIQUID_GLASS_STYLE_KIT_ID = "mio_liquid_glass"
        const val M3E_STYLE_KIT_ID = "mio_m3e"
        const val LEGACY_CLASSIC_STYLE_KIT_ID = "mio_classic"

        /** 历史已下线/保留风格包 ID 集合（供 L2A 内核中立消费，避免直引具体遗留常量名）。 */
        val RESERVED_LEGACY_STYLE_KIT_IDS: Set<String> = setOf(LEGACY_CLASSIC_STYLE_KIT_ID)

        /** 入口归一与历史迁移：空白或已下线的 mio_classic 静默回落至默认 mio_floating，其余保留去空白后的 id。 */
        fun normalizeStyleKitId(raw: String?): String {
            val trimmed = raw?.trim().orEmpty()
            return if (trimmed.isEmpty() || trimmed == LEGACY_CLASSIC_STYLE_KIT_ID) {
                DEFAULT_STYLE_KIT_ID
            } else {
                trimmed
            }
        }
    }
}
