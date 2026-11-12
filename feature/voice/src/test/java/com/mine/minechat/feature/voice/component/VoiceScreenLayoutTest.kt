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

// 语音两页的 Compose 布局冒烟（Robolectric/JVM）：只挂页面跑完测量+布局，能布局完 = 过。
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

    // ---- 详情页 ----

    // 回归主案：详情页表单能布局完（滚动归属不得重复）。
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
                    onInstructionChange = {},
                    onBaseUrlChange = {},
                    onApiKeyChange = {},
                    onPathChange = {},
                    onFormatChange = {},
                    onMaxCharsChange = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // MiMo TTS 多一块「风格指令」多行输入区，单独钉一条（多行分支走 CursorFollowTextField）。
    @Test
    fun `详情页能完成布局（MiMo TTS 含风格指令）`() {
        compose.setContent {
            MineChatTheme {
                VoiceDetailContent(
                    state = VoiceDetailUiState(
                        draft = profile(VoiceKind.TTS, VoiceProtocol.MiMo)
                            .copy(instruction = "温柔低沉的御姐音，语速略慢"),
                        savedName = "小米合成",
                        loaded = true,
                    ),
                    onBack = {},
                    onNameChange = {},
                    onModelChange = {},
                    onVoiceChange = {},
                    onInstructionChange = {},
                    onBaseUrlChange = {},
                    onApiKeyChange = {},
                    onPathChange = {},
                    onFormatChange = {},
                    onMaxCharsChange = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // ASR 详情页分区比 TTS 少，单独钉一条。
    @Test
    fun `详情页能完成布局（ASR）`() {
        compose.setContent {
            MineChatTheme {
                VoiceDetailContent(
                    state = VoiceDetailUiState(
                        draft = profile(VoiceKind.ASR, VoiceProtocol.MiMo),
                        savedName = "小米识别",
                        loaded = true,
                    ),
                    onBack = {},
                    onNameChange = {},
                    onModelChange = {},
                    onVoiceChange = {},
                    onInstructionChange = {},
                    onBaseUrlChange = {},
                    onApiKeyChange = {},
                    onPathChange = {},
                    onFormatChange = {},
                    onMaxCharsChange = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 空态走 contentScrollable = false + fillMaxSize 分支，与表单滚动归属相反，单独钉一条。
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
                    onInstructionChange = {},
                    onBaseUrlChange = {},
                    onApiKeyChange = {},
                    onPathChange = {},
                    onFormatChange = {},
                    onMaxCharsChange = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 载入中：骨架本身也得能布局。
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
                    onInstructionChange = {},
                    onBaseUrlChange = {},
                    onApiKeyChange = {},
                    onPathChange = {},
                    onFormatChange = {},
                    onMaxCharsChange = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // ---- 列表页 ----

    // 列表页有数据：列表自己持滚动。
    @Test
    fun `列表页有数据能完成布局`() {
        compose.setContent {
            MineChatTheme {
                VoiceContent(
                    state = VoiceUiState(
                        ttsProfiles = listOf(profile(VoiceKind.TTS)),
                        asrProfiles = listOf(profile(VoiceKind.ASR, VoiceProtocol.MiMo)),
                    ),
                    onBack = {},
                    onAddClick = {},
                    onProfileClick = {},
                    onToggleEnabled = {},
                    onDeleteRequest = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 列表页空态：EmptyStateHint 的 fillMaxSize 同样要有界。
    @Test
    fun `列表页空态能完成布局`() {
        compose.setContent {
            MineChatTheme {
                VoiceContent(
                    state = VoiceUiState(),
                    onBack = {},
                    onAddClick = {},
                    onProfileClick = {},
                    onToggleEnabled = {},
                    onDeleteRequest = {},
                )
            }
        }
        compose.waitForIdle()
    }
}