package com.mine.minechat.navigation

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.RegexGroup
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.feature.preset.PresetViewModel
import com.mine.minechat.feature.regex.RegexGroupViewModel
import com.mine.minechat.feature.worldbook.WorldBookViewModel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 提示注入页 Compose 布局冒烟（Robolectric/JVM）：只 setContent + waitForIdle，判断树能不能被测量。
// 用裸 Application 当宿主绕开 Koin（进程级单例，多条用例会炸）；VM 用 fake 仓库显式构造
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PromptInjectionScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun screen(
        presets: List<TavernPreset> = emptyList(),
        books: List<WorldBook> = emptyList(),
        groups: List<RegexGroup> = emptyList(),
    ) {
        // VM 必须在 setContent 之前建好：放进组合里会随重组重建
        val presetViewModel = PresetViewModel(FakePresetRepository(presets), FakeRegexRepository())
        val worldBookViewModel = WorldBookViewModel(FakeWorldBookRepository(books))
        val regexGroupViewModel = RegexGroupViewModel(FakeRegexGroupRepository(groups), FakeRegexRepository())
        compose.setContent {
            MineChatTheme {
                PromptInjectionScreen(
                    onBack = {},
                    onPresetClick = {},
                    onBookClick = {},
                    onGroupClick = {},
                    presetViewModel = presetViewModel,
                    worldBookViewModel = worldBookViewModel,
                    regexGroupViewModel = regexGroupViewModel,
                )
            }
        }
        compose.waitForIdle()
    }

    // 空态：三段数据全空
    @Test
    fun `提示注入页空态能完成布局`() {
        screen()
    }

    // 有数据：三段各一条最简记录
    @Test
    fun `提示注入页有数据能完成布局`() {
        screen(
            presets = listOf(TavernPreset(id = "p1", name = "默认预设")),
            books = listOf(WorldBook(id = "w1", name = "主线设定集")),
            groups = listOf(RegexGroup(id = "g1", name = "去思维链套装")),
        )
    }
}