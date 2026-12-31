package com.mine.mio.core.designsystem.theme.style

import com.mine.mio.core.designsystem.theme.BaseColorInput

/**
 * Release 变体物理 0 字节空壳：严禁包含任何 IDE 预览色板或兜底风格包。
 */
internal object IdePreviewStyleFixture {
    fun resolveBaseColorInput(
        @Suppress("UNUSED_PARAMETER") isDark: Boolean,
        @Suppress("UNUSED_PARAMETER") inspectionMode: Boolean,
    ): BaseColorInput = throw IllegalStateException("IdePreviewStyleFixture is stripped in release builds")

    fun previewStylePack(
        @Suppress("UNUSED_PARAMETER") inspectionMode: Boolean,
    ): StylePack = throw IllegalStateException("IdePreviewStyleFixture is stripped in release builds")
}
