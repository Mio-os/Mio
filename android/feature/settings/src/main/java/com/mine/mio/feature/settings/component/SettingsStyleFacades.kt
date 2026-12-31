package com.mine.mio.feature.settings.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalInspectionMode
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.style.DevStylePackController
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap

/**
 * 外观设置模块解析配置期门面：
 * - 真实运行期（`LocalInspectionMode == false`）严格消费注入门面或经 `StyleSystemBootstrap` Fail-Fast 获取；
 * - 仅在 IDE `@Preview`（`LocalInspectionMode == true`）且未初始化时返回 `null`，避免 `@Preview` 直导 L1/L2B。
 */
@Composable
internal fun rememberSettingsColorCatalog(explicit: ColorCatalogFacade? = null): ColorCatalogFacade? =
    explicit ?: if (LocalInspectionMode.current && !StyleSystemBootstrap.isInitialized) {
        null
    } else {
        StyleSystemBootstrap.colorCatalog
    }

@Composable
internal fun rememberSettingsDevController(explicit: DevStylePackController? = null): DevStylePackController? =
    explicit ?: if (LocalInspectionMode.current && !StyleSystemBootstrap.isInitialized) {
        null
    } else {
        StyleSystemBootstrap.devController
    }
