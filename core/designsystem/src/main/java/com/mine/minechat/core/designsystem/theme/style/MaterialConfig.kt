package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

// 材质配置（P5，D4/D17）：全局默认 + 槽位覆盖（键 = 槽位名，按需诞生、不预铺）。
// 全 null = 跟随内置包现状（MineGlass/MineSolid，观感与 P4 前一致）。
@Immutable
data class MaterialConfig(
    val global: SurfaceSpec? = null,
    val slotOverrides: Map<String, SurfaceSpec> = emptyMap(),
)

// 材质配置广播：app 根层由 DataStore 流 provide；未 provide = 空配置（现状观感）
val LocalMaterialConfig = staticCompositionLocalOf { MaterialConfig() }
