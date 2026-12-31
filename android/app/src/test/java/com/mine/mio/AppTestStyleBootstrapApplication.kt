package com.mine.mio

import android.app.Application
import com.mine.mio.core.color.AndroidColorCatalogFacade
import com.mine.mio.core.color.AndroidColorSource
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.designsystem.theme.style.packs.MioBuiltInStylePacks

/**
 * Robolectric 专用轻量 Application：仅执行 [StyleSystemBootstrap] 同步装配，
 * 不触发 [MioApp] 的 Rust 内核/Koin/StrictMode 副作用，供 `:app` 下所有 Compose/主题单测通过 `@Config(application = ...)` 复用。
 */
class AppTestStyleBootstrapApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        StyleSystemBootstrap.initialize(
            colorSource = AndroidColorSource,
            colorCatalog = AndroidColorCatalogFacade,
            devController = MioBuiltInStylePacks.devController(),
            primaryPackId = MioBuiltInStylePacks.PRIMARY_PACK_ID,
            builtInPacks = MioBuiltInStylePacks.builtIn,
        )
    }
}
