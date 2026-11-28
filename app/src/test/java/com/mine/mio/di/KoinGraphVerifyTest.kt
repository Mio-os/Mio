package com.mine.mio.di

import com.mine.mio.core.repository.di.repositoryModule
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.feature.settings.SettingsThemeCreateViewModel
import com.mine.mio.feature.settings.SettingsThemeEditViewModel
import com.mine.mio.feature.tools.SessionLocalToolsViewModel
import android.app.Application
import android.content.Context
import org.junit.jupiter.api.Test
import org.koin.core.Koin
import org.koin.core.module.Module
import org.koin.dsl.module
import org.koin.test.verify.definition
import org.koin.test.verify.injectedParameters
import org.koin.test.verify.verify
import kotlinx.coroutines.CoroutineScope
import java.io.File

// Koin 图静态校验门禁：装机前拦截「缺绑定 / 反射装配参数无定义」家族
// （2026-11-08 三案：CoroutineDispatcher 默认参走 viewModelOf 反射、flowDao 漏注册——编译期全静默，运行期才炸）。
// ⚠ verifyAll 是逐模块独立校验（跨模块依赖必误报）——必须用伞模块 includes 全部顶层模块后单点 verify，
//   伞内清单必须与 MioApp.startKoin 的 modules(...) 完全同源，漏一个顶层模块就整族误报。
// extraTypes = lambda 体内现算的构造参数类型白名单（verify 看不见 lambda 体，只认图内定义）。
// 只做静态解析检查（不实例化任何定义）；androidContext() 等运行期注入物在 lambda 体内，静态面不可见、无需提供。
class KoinGraphVerifyTest {

    private fun runtimeGraph(): Module = module {
        includes(appModule, repositoryModule, backendRouterModule)
    }

    @Test
    fun `全模块图静态可解析——缺绑定与反射参数无定义在装机前拦截`() {
        runtimeGraph().verify(
            injections = injectedParameters(
                // Android 的 ViewModel 创建上下文为创作库的两种草稿注入 SavedStateHandle。
                definition<com.mine.mio.feature.creation.CreationLibraryViewModel>(androidx.lifecycle.SavedStateHandle::class),
                definition<com.mine.mio.feature.creation.VideoCreationModel>(androidx.lifecycle.SavedStateHandle::class),
                definition<com.mine.mio.feature.chat.RunInterventionViewModel>(SessionConfigOwner::class),
                definition<SessionLocalToolsViewModel>(SessionConfigOwner::class),
                definition<SettingsThemeCreateViewModel>(ThemeColorMode::class),
                definition<SettingsThemeEditViewModel>(String::class),
            ),
            extraTypes = listOf(
                File::class, CoroutineScope::class, Context::class, Application::class, Koin::class,
                Lazy::class, com.mine.mio.core.remote.BackendHandle::class,
                Function0::class, Function1::class, Function2::class, Function3::class, Function4::class,
            ),
        )
    }
}
