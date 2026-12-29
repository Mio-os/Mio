package com.mine.mio.di

import android.app.Application
import android.content.Context
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.style.DevStylePackController
import com.mine.mio.core.domain.api.MioAgentPorts
import com.mine.mio.core.domain.api.MioAssetPorts
import com.mine.mio.core.domain.api.MioAutomationPorts
import com.mine.mio.core.domain.api.MioChatPorts
import com.mine.mio.core.domain.api.MioDomainToolPorts
import com.mine.mio.core.domain.api.MioMediaPorts
import com.mine.mio.core.domain.api.MioSystemPorts
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.feature.settings.SettingsThemeCreateViewModel
import com.mine.mio.feature.settings.SettingsThemeEditViewModel
import com.mine.mio.feature.tools.SessionLocalToolsViewModel
import java.io.File
import kotlin.reflect.KClass
import kotlin.reflect.full.memberProperties
import kotlinx.coroutines.CoroutineScope
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.koin.core.Koin
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.module.Module
import org.koin.dsl.module
import org.koin.test.verify.definition
import org.koin.test.verify.injectedParameters
import org.koin.test.verify.verify

// Koin 图静态校验门禁：装机前拦截「缺绑定 / 反射装配参数无定义」家族。
// Rust 单核下各 feature ViewModel 通过 `get<MioApi>().*` 取得 7 大领域子门面端口，
// 故由 `mioApiPortTypes()` 反射收集 `MioApi` 暴露的端口类型并入 `extraTypes`（仍会拦截任何不在图内也不在 MioApi 上的类型）。
class KoinGraphVerifyTest {

    private fun runtimeGraph(): Module = module {
        includes(appModule, clientStorageModule, backendRouterModule)
    }

    private fun mioApiPortTypes(): List<KClass<*>> = listOf(
        MioChatPorts::class,
        MioAgentPorts::class,
        MioAssetPorts::class,
        MioAutomationPorts::class,
        MioDomainToolPorts::class,
        MioMediaPorts::class,
        MioSystemPorts::class,
    ).flatMap { facade ->
        facade.memberProperties.mapNotNull { it.returnType.classifier as? KClass<*> }
    }.distinct()

    @Test
    fun `全模块图静态可解析——缺绑定与反射参数无定义在装机前拦截`() {
        runtimeGraph().verify(
            injections = injectedParameters(
                definition<com.mine.mio.feature.creation.CreationLibraryViewModel>(androidx.lifecycle.SavedStateHandle::class),
                definition<com.mine.mio.feature.creation.VideoCreationModel>(androidx.lifecycle.SavedStateHandle::class),
                definition<SessionLocalToolsViewModel>(SessionConfigOwner::class),
                definition<SettingsThemeCreateViewModel>(ThemeColorMode::class),
                definition<SettingsThemeEditViewModel>(String::class),
            ),
            extraTypes = listOf(
                File::class, CoroutineScope::class, Context::class, Application::class, Koin::class,
                Lazy::class, com.mine.mio.core.remote.MioClient::class,
                Function0::class, Function1::class, Function2::class, Function3::class, Function4::class,
            ) + mioApiPortTypes(),
        )
    }

    @OptIn(KoinInternalApi::class)
    @Test
    fun tA12_koinGraphExplicitlyBindsColorCatalogFacadeAndDevStylePackController() {
        val registeredTypes = buildSet {
            fun visit(module: Module) {
                addAll(module.mappings.keys)
                module.includedModules.forEach(::visit)
            }
            visit(runtimeGraph())
        }.map { it.substringBefore("::") }.toSet()

        assertTrue(
            ColorCatalogFacade::class.qualifiedName in registeredTypes,
            "appModule must explicitly bind ColorCatalogFacade in Koin graph, found=$registeredTypes",
        )
        assertTrue(
            DevStylePackController::class.qualifiedName in registeredTypes,
            "appModule must explicitly bind DevStylePackController in Koin graph, found=$registeredTypes",
        )
    }
}
