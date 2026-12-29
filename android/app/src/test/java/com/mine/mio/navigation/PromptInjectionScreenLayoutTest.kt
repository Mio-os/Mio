package com.mine.mio.navigation

import com.mine.mio.AppTestStyleBootstrapApplication
import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.feature.preset.PresetViewModel
import com.mine.mio.feature.regex.RegexGroupViewModel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 提示注入页 Compose 布局冒烟（Robolectric/JVM）：只 setContent + waitForIdle，判断树能不能被测量。
// 用裸 Application 当宿主绕开 Koin（进程级单例，多条用例会炸）；VM 用 fake 仓库显式构造
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = AppTestStyleBootstrapApplication::class)
class PromptInjectionScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun screen(
        presets: List<TavernPreset> = emptyList(),
        groups: List<RegexGroup> = emptyList(),
    ) {
        val presetViewModel = PresetViewModel(FakePresetRepository(presets))
        val regexGroupViewModel = RegexGroupViewModel(FakeRegexGroupRepository(groups), FakeRegexRepository())
        compose.setContent {
            MioTheme {
                PromptInjectionScreen(
                    onBack = {},
                    onPresetClick = {},
                    onGroupClick = {},
                    presetViewModel = presetViewModel,
                    regexGroupViewModel = regexGroupViewModel,
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `提示注入页空态能完成布局`() {
        screen()
    }

    @Test
    fun `提示注入页有数据能完成布局`() {
        screen(
            presets = listOf(TavernPreset(id = "p1", name = "默认预设")),
            groups = listOf(RegexGroup(id = "g1", name = "去思维链套装")),
        )
    }
}