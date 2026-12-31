package com.mine.mio.core.designsystem.theme.style

import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.ColorSource

/**
 * Android 端色彩源与风格包三层解耦唯一装配咽喉：
 * - 生产进程必须在 `MioApp.onCreate()` 主进程初始化阶段（早于 Compose 渲染与 Koin 启动）同步调用 [initialize]；
 * - 未装配前在真实运行期读取任意门面或解析风格包一律立即抛出 [IllegalStateException]（零静默兜底）。
 */
object StyleSystemBootstrap {
    private data class State(
        val colorSource: ColorSource,
        val colorCatalog: ColorCatalogFacade,
        val devController: DevStylePackController,
    )

    private val lock = Any()

    @Volatile
    private var state: State? = null

    val isInitialized: Boolean
        get() = state != null && StylePackRegistry.isInitialized

    val colorSource: ColorSource
        get() = state?.colorSource
            ?: error("StyleSystemBootstrap.initialize() has not been called before accessing colorSource")

    val colorCatalog: ColorCatalogFacade
        get() = state?.colorCatalog
            ?: error("StyleSystemBootstrap.initialize() has not been called before accessing colorCatalog")

    val devController: DevStylePackController
        get() = state?.devController
            ?: error("StyleSystemBootstrap.initialize() has not been called before accessing devController")

    fun initialize(
        colorSource: ColorSource,
        colorCatalog: ColorCatalogFacade,
        devController: DevStylePackController,
        primaryPackId: String,
        builtInPacks: List<StylePack>,
        reservedLegacyIds: Set<String> = emptySet(),
    ) {
        synchronized(lock) {
            if (isInitialized) {
                check(StylePackRegistry.primaryPackId == primaryPackId) {
                    "StyleSystemBootstrap already initialized with primaryPackId='${StylePackRegistry.primaryPackId}', " +
                        "cannot re-initialize with '$primaryPackId'"
                }
                val existingIds = StylePackRegistry.builtIn.map { it.id }
                val requestedIds = builtInPacks.map { it.id }
                check(existingIds == requestedIds) {
                    "StyleSystemBootstrap already initialized with builtInPacks=$existingIds, " +
                        "cannot re-initialize with $requestedIds"
                }
                return
            }
            StylePackRegistry.initializeBuiltIns(
                primaryPackId = primaryPackId,
                packs = builtInPacks,
                reservedLegacyIds = reservedLegacyIds,
            )
            state = State(
                colorSource = colorSource,
                colorCatalog = colorCatalog,
                devController = devController,
            )
        }
    }

    fun resetForTest() {
        synchronized(lock) {
            val previous = state
            state = null
            previous?.devController?.resetForTest()
            StylePackRegistry.resetForTest()
        }
    }
}
