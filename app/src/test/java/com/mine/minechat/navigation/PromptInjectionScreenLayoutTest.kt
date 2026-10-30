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

/**
 * 提示注入页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观——判断的是「这棵树能不能被测量」。
 *
 * 骨架归属：[PromptInjectionScreen] → `SettingsTabsPage`（三页签，`swipeable = true`
 * ⇒ `HorizontalPager` 视口恒定、页内竖滚，且 `beyondViewportPageCount = 1` 会预组合相邻页）。
 * 三个页签体是 feature 模块的 `XxxListHost`（`embedded = true`，不再套各自的骨架）——
 * 三个模块互不依赖，只有 `app` 能聚合，故本文件的冒烟同时是这条聚合链的测量回归。
 *
 * 三个 VM 都是普通构造注入（默认 `koinViewModel()`），显式传 fake 仓库构造的实例即可绕开 Koin，
 * 详见 [FakePresetRepository] / [FakeWorldBookRepository] / [FakeRegexGroupRepository]。
 *
 * **`application = Application::class`（不是默认的 `MineChatApp`）**：本模块是 application 模块，
 * 合并清单里的 `android:name` 指向 `MineChatApp`，它 `onCreate` 里 `startKoin { }`；而 Koin 的
 * `GlobalContext` 是**进程级静态单例**，Robolectric 下同一 classloader 里跑多条用例 ⇒ 第二条起
 * 必然 `KoinApplicationAlreadyStartedException`。布局冒烟不需要 DI 容器（VM 全是显式传入），
 * 故改用裸 `Application` 当宿主，把 Koin 启动整块绕开。
 */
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
        // VM 必须在 setContent 之前建好：放进组合里会随每次重组重建（状态与副作用全丢）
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

    /** 空态：三段数据全空（默认落在「预设」段 ⇒ `EmptyStateHint(fillMaxSize)`；相邻「世界书」段由 Pager 预组合）。 */
    @Test
    fun `提示注入页空态能完成布局`() {
        screen()
    }

    /** 有数据：三段各一条最简记录（当前段 = 预设卡片列，另两段由 Pager 按需组合）。 */
    @Test
    fun `提示注入页有数据能完成布局`() {
        screen(
            presets = listOf(TavernPreset(id = "p1", name = "默认预设")),
            books = listOf(WorldBook(id = "w1", name = "主线设定集")),
            groups = listOf(RegexGroup(id = "g1", name = "去思维链套装")),
        )
    }
}