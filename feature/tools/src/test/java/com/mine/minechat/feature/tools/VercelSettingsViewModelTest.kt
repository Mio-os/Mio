package com.mine.minechat.feature.tools

import com.mine.minechat.core.domain.tool.VercelGateway
import com.mine.minechat.core.domain.tool.VercelGatewayResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VercelSettingsViewModelTest {
    @Test
    fun `草稿只在保存时生效且测试读取已保存密钥`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repo = FakeToolSettingsRepository()
            val testedKeys = mutableListOf<String>()
            val gateway = object : VercelGateway {
                override suspend fun search(query: String): VercelGatewayResult {
                    testedKeys += repo.vercelGatewayApiKey.value
                    assertEquals("Vercel AI Gateway 文档", query)
                    return VercelGatewayResult.Success("正文")
                }
                override suspend fun fetch(url: String): VercelGatewayResult = error("设置页只测试搜索")
            }
            val vm = VercelSettingsViewModel(repo, gateway)
            advanceUntilIdle()
            assertFalse(vm.state.value.canTest)
            vm.onEdit(" first-token ")
            vm.onTest()
            advanceUntilIdle()
            assertTrue(testedKeys.isEmpty())
            assertEquals("", repo.vercelGatewayApiKey.value)
            vm.onSave()
            advanceUntilIdle()
            assertEquals("first-token", repo.vercelGatewayApiKey.value)
            assertTrue(vm.state.value.canTest)
            vm.onTest()
            advanceUntilIdle()
            assertEquals(listOf("first-token"), testedKeys)
            assertEquals(R.string.tools_vercel_test_success, vm.state.value.status)

            vm.onEdit("")
            vm.onSave()
            advanceUntilIdle()
            assertEquals("", repo.vercelGatewayApiKey.value)
            assertFalse(vm.state.value.canTest)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
