package com.mine.mio.core.designsystem.theme.style.packs

import com.mine.mio.core.designsystem.theme.style.DevStylePackController
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.packs.debug.createDevStylePackController
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPackId

/**
 * Mio 正式内置风格包装配清单（仅由 `:app` 启动装配层与测试夹具消费，严禁 `:feature:*` 直接导入）。
 */
object MioBuiltInStylePacks {
    const val PRIMARY_PACK_ID: String = MioOriginalPackId
    val RESERVED_LEGACY_IDS: Set<String> = setOf("mio_classic")

    val builtIn: List<StylePack> = listOf(
        MioOriginalPack,
        NeumorphismPack,
        LiquidGlassPack,
        M3ePack,
    )

    fun devController(): DevStylePackController = createDevStylePackController()
}
