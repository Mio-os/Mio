package com.mine.mio.core.color

import com.mine.mio.core.color.preset.ClaudePreset
import com.mine.mio.core.color.preset.HolstPreset
import com.mine.mio.core.color.preset.IndigoPreset
import com.mine.mio.core.color.preset.InkstonePreset
import com.mine.mio.core.color.preset.PineInkPreset
import com.mine.mio.core.designsystem.theme.PresetColorEntry

/**
 * 全部内置预设主题（首项 Claude 为显式主预设，与 Desktop 5 套内置主题保持一致）。
 */
val PresetThemes: List<PresetColorEntry> by lazy {
    listOf(
        ClaudePreset,
        HolstPreset,
        PineInkPreset,
        InkstonePreset,
        IndigoPreset,
    )
}
