package com.mine.minechat.feature.preset

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 预设条目编辑页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`，抓布局期约束违反。**不点、不测外观**。
 *
 * 页面主体 `PresetEntryContent` 是 private，只能经公开的 [PresetEntryScreen] 挂载——
 * 故直接 `new` 一个带空仓库 fake 的 VM 传入（不走 Koin）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PresetEntryScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private class FakePresetRepository(private val preset: TavernPreset?) : PresetRepository {
        override val presets: Flow<List<TavernPreset>> = MutableStateFlow(emptyList())
        override suspend fun getById(id: String): TavernPreset? = preset
        override suspend fun upsert(preset: TavernPreset) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private fun screen(preset: TavernPreset?) {
        compose.setContent {
            MineChatTheme {
                PresetEntryScreen(
                    presetId = "p1",
                    entryIndex = 0,
                    viewModel = PresetEntryViewModel(FakePresetRepository(preset)),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private fun preset(entry: PresetEntry) =
        TavernPreset(id = "p1", name = "默认预设", entries = listOf(entry))

    /** 空态（条目已不存在）：`loaded && !exists` → 缺失提示（`fillMaxSize` 居中）。 */
    @Test
    fun `预设条目页空态能完成布局`() {
        screen(null)
    }

    /** 正式表单：基础页签（名称 + 内容）。 */
    @Test
    fun `预设条目页能完成布局`() {
        screen(preset(PresetEntry(entryIndex = 0, identifier = "main", name = "主提示词")))
    }

    /** marker 条目：顶部只读横幅 + 全字段禁用（多一块布局元素）。 */
    @Test
    fun `预设条目页只读形态能完成布局`() {
        screen(preset(PresetEntry(entryIndex = 0, identifier = "jailbreak", marker = true)))
    }
}