package com.mine.mio.feature.provider

import com.mine.mio.core.model.PromptCacheTtl
import com.mine.mio.core.model.ProtocolDialectPatch
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ServerStateMode
import com.mine.mio.core.model.validateStrictDialectPatchJson
import com.mine.mio.feature.provider.component.dialectPresetsFor
import com.mine.mio.feature.provider.component.encodeDialectPatchJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DialectProfileSectionTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `五协议均存在内置方言预设且编码补丁严格通过服务端校验`() {
        for (protocol in ProviderType.entries) {
            val presets = dialectPresetsFor(protocol)
            assertTrue(presets.isNotEmpty(), "protocol=$protocol must expose at least one preset")
            for (preset in presets) {
                val encoded = encodeDialectPatchJson(ProtocolDialectPatch(presetId = preset.id))
                assertTrue(
                    validateStrictDialectPatchJson(encoded).isSuccess,
                    "encoded preset=${preset.id} must pass strict validator: $encoded",
                )
            }
        }
        assertEquals("", encodeDialectPatchJson(ProtocolDialectPatch()))
        val rich = encodeDialectPatchJson(
            ProtocolDialectPatch(
                presetId = "claude_2026_10",
                promptCacheTtl = PromptCacheTtl.Ephemeral1h,
                strictClaude202610 = true,
                enableServerCompaction = true,
            ),
        )
        assertTrue(validateStrictDialectPatchJson(rich).isSuccess, "rich patch must validate: $rich")
        val chained = encodeDialectPatchJson(ProtocolDialectPatch(serverStateMode = ServerStateMode.ChainedIfEligible))
        assertTrue(validateStrictDialectPatchJson(chained).isSuccess, "chained patch must validate: $chained")
    }

    @Test
    fun `ProviderDetailViewModel保存合法方言配置并拦截非法JSON`() = runTest {
        val repo = FakeProviderRepository().apply { stored["p1"] = storedProvider() }
        val vm = ProviderDetailViewModel(
            repo,
            FakeModelRepository(),
            FakeRemoteModelRepository(),
            FakeChatStreamRepository(),
        )
        vm.load("p1")

        // 非法 JSON 被拦下且不落库
        vm.onProtocolConfigChange("{invalid")
        assertFalse(vm.onSave())
        assertTrue(repo.upserts.isEmpty())

        // 未知键被严格校验拦下且不落库
        vm.onProtocolConfigChange("""{"unknownFutureKey":true}""")
        assertFalse(vm.onSave())
        assertTrue(repo.upserts.isEmpty())

        // 合法补丁落库并持久化 protocolConfig
        val validJson = encodeDialectPatchJson(
            ProtocolDialectPatch(presetId = "claude_2026_10", promptCacheTtl = PromptCacheTtl.Ephemeral1h),
        )
        vm.onProtocolConfigChange(validJson)
        assertTrue(vm.onSave())
        assertEquals(validJson, repo.upserts.single().protocolConfig)
    }
}
