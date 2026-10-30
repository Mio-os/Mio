package com.mine.minechat.feature.voice.component

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.VoiceProtocol
import com.mine.minechat.feature.voice.VoiceDetailUiState
import com.mine.minechat.feature.voice.VoiceUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 语音两页的 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * ## 这批测试存在的唯一理由
 *
 * 2026-10-30 真机崩溃：`Vertically scrollable component was measured with an infinity
 * maximum height constraints` —— 我在 `SettingsPage`（自带滚动）里又套了一层
 * `verticalScroll`。**VM 状态机全绿**，崩在布局期。
 *
 * 所以这里**不测外观、不测交互、不点任何东西**：只把一个页面挂上去，
 * 让 Compose 真的测量 + 布局一遍。**能布局完 = 过**。
 * 这跟「UI 验收」（人眼判断好不好看）是两回事，不越 UI 禁区。
 *
 * ## 为什么用 Robolectric 而不是 androidTest
 *
 * 秒级、不需要设备、CI 可跑。代价是 Robolectric 需要指定 SDK——
 * 用 [Config] 钉在 36（= targetSdk），避免依赖本机装的 android-all 版本。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VoiceScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun profile(
        kind: VoiceKind = VoiceKind.TTS,
        protocol: VoiceProtocol = VoiceProtocol.OpenAICompat,
    ) = VoiceProfile(
        id = "p1",
        name = "测试配置",
        kind = kind,
        protocol = protocol,
        model = "m",
    )

    // ---- 详情页（崩溃现场）----

    /**
     * **回归主案**：详情页能布局完。
     *
     * 这条若红，说明 `SettingsPage` 的滚动归属又被写重复了
     * （骨架默认 `contentScrollable = true`，调用方不得再套 `verticalScroll`）。
     */
    @Test
    fun `详情页能完成布局（TTS）`() {
        compose.setContent {
            MineChatTheme {
                VoiceDetailContent(
                    state = VoiceDetailUiState(
                        draft = profile(VoiceKind.TTS),
                        savedName = "测试配置",
                        loaded = true,
                    ),
                    onBack = {},
                    onNameChange = {},
                    onModelChange = {},
                    onVoiceChange = {},
                    onBaseUrlChange = {},
                    onApiKeyChange = {},
                    onPathChange = {},
                    onFormatChange = {},
                    onMaxCharsChange = {},
                    onProtocolChange = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** ASR 详情页：分区比 TTS 少（无「输出」），但同样是套骨架的表单，单独钉一条防只修了一支。 */
    @Test
    fun `详情页能完成布局（ASR）`() {
        compose.setContent {
            MineChatTheme {
                VoiceDetailContent(
                    state = VoiceDetailUiState(
                        draft = profile(VoiceKind.ASR, VoiceProtocol.XiaomiMiMo),
                        savedName = "小米识别",
                        loaded = true,
                    ),
                    onBack = {},
                    onNameChange = {},
                    onModelChange = {},
                    onVoiceChange = {},
                    onBaseUrlChange = {},
                    onApiKeyChange = {},
                    onPathChange = {},
                    onFormatChange = {},
                    onMaxCharsChange = {},
                    onProtocolChange = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /**
     * 空态（配置不存在）：走的是 `contentScrollable = false` + `fillMaxSize` 分支。
     *
     * 这条单独存在的理由：空态与表单的滚动归属**正好相反**（一个关骨架滚、一个用骨架滚），
     * 改一处很容易把另一处也改坏。
     */
    @Test
    fun `详情页空态能完成布局`() {
        compose.setContent {
            MineChatTheme {
                VoiceDetailContent(
                    state = VoiceDetailUiState(loaded = true, notFound = true),
                    onBack = {},
                    onNameChange = {},
                    onModelChange = {},
                    onVoiceChange = {},
                    onBaseUrlChange = {},
                    onApiKeyChange = {},
                    onPathChange = {},
                    onFormatChange = {},
                    onMaxCharsChange = {},
                    onProtocolChange = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 载入中（`loaded = false`）：内容为空，但骨架本身也得能布局。 */
    @Test
    fun `详情页载入态能完成布局`() {
        compose.setContent {
            MineChatTheme {
                VoiceDetailContent(
                    state = VoiceDetailUiState(),
                    onBack = {},
                    onNameChange = {},
                    onModelChange = {},
                    onVoiceChange = {},
                    onBaseUrlChange = {},
                    onApiKeyChange = {},
                    onPathChange = {},
                    onFormatChange = {},
                    onMaxCharsChange = {},
                    onProtocolChange = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // ---- 列表页 ----

    /** 列表页有数据：`SettingsTabsPage` + 卡片列表，列表自己持滚动（页签骨架不提供）。 */
    @Test
    fun `列表页有数据能完成布局`() {
        compose.setContent {
            MineChatTheme {
                VoiceContent(
                    state = VoiceUiState(
                        ttsProfiles = listOf(profile(VoiceKind.TTS)),
                        asrProfiles = listOf(profile(VoiceKind.ASR, VoiceProtocol.XiaomiMiMo)),
                    ),
                    onBack = {},
                    onAddClick = {},
                    onProfileClick = {},
                    onDeleteRequest = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 列表页空态：`EmptyStateHint` 的 `fillMaxSize` 落在页签内容槽里，同样要有界。 */
    @Test
    fun `列表页空态能完成布局`() {
        compose.setContent {
            MineChatTheme {
                VoiceContent(
                    state = VoiceUiState(),
                    onBack = {},
                    onAddClick = {},
                    onProfileClick = {},
                    onDeleteRequest = {},
                )
            }
        }
        compose.waitForIdle()
    }
}