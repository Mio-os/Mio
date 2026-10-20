package com.mine.minechat.feature.workenv

import com.mine.minechat.core.domain.repository.LinuxEnvRepository
import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * [LinuxEnvViewModel] 契约单测（纯 JVM，仓库 fake）：状态机流原样投影 +
 * 三动作防重入（busy 在飞拦截 + Downloading/Extracting 派生态拦截）+ 结果文本进 snackbar 一次性消费。
 * 仓库契约：失败 = 可读文本返回、绝不抛业务异常 ⇒ VM 无 try/catch，fake 同语义（gate 模拟在飞调用）。
 * uiState 是 asStateFlow 直读（无 WhileSubscribed，免订阅）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LinuxEnvViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeLinuxEnvRepository : LinuxEnvRepository {
        override val status = MutableStateFlow<LinuxEnvStatus>(LinuxEnvStatus.NotInstalled)
        val installCalls = mutableListOf<Int>()
        val uninstallCalls = mutableListOf<Int>()
        var installResult: String? = null
        var uninstallResult: String? = null
        var installGate: CompletableDeferred<Unit>? = null
        private val image = RootfsImageInfo(imageId = "alpine", displayName = "Alpine", version = "3.20", abi = "arm64-v8a")
        override suspend fun install(): String? {
            installCalls += 1
            installGate?.await()
            val result = installResult
            if (result == null) status.value = LinuxEnvStatus.Installed(image) // 成功即回流：状态机翻新
            return result
        }
        override suspend fun reinstall(): String? = TODO()
        override suspend fun uninstall(): String? {
            uninstallCalls += 1
            val result = uninstallResult
            if (result == null) status.value = LinuxEnvStatus.NotInstalled // 成功即回流：状态机翻新
            return result
        }
        override suspend fun imageInfo(): RootfsImageInfo? = TODO()
    }

    @Test
    fun `安装调用在飞期间再点被防重入拦截`() = runTest {
        val repo = FakeLinuxEnvRepository()
        val gate = CompletableDeferred<Unit>()
        repo.installGate = gate
        val vm = LinuxEnvViewModel(repo)
        vm.onInstallClick()
        vm.onInstallClick()
        assertEquals(1, repo.installCalls.size, "busy=true 在飞：第二次点击直接 return 不进仓库")
        assertTrue(vm.uiState.value.busy)
        gate.complete(Unit)
        runCurrent()
        assertFalse(vm.uiState.value.busy, "调用返回后复位")
    }

    @Test
    fun `状态为下载中时点安装直接返回`() = runTest {
        val repo = FakeLinuxEnvRepository()
        val vm = LinuxEnvViewModel(repo)
        repo.status.value = LinuxEnvStatus.Downloading(50)
        vm.onInstallClick()
        assertTrue(repo.installCalls.isEmpty(), "installing 派生态（Downloading）拦截：不重复起安装")
        assertEquals(LinuxEnvStatus.Downloading(50), vm.uiState.value.status, "状态机流原样投影")
    }

    @Test
    fun `卸载确认关弹窗错误文本进消息`() = runTest {
        val repo = FakeLinuxEnvRepository().apply { uninstallResult = "卸载失败：目录被占用" }
        val vm = LinuxEnvViewModel(repo)
        vm.onUninstallRequest()
        assertTrue(vm.uiState.value.showUninstallDialog)
        vm.onUninstallConfirm()
        val s = vm.uiState.value
        assertFalse(s.showUninstallDialog, "确认即关弹窗（closeDialog=true）")
        assertFalse(s.busy)
        assertEquals("卸载失败：目录被占用", s.message, "仓库返回的非 null 文本进 snackbar")
        assertEquals(1, repo.uninstallCalls.size)
    }

    @Test
    fun `成功静默消息空失败消息可清位防重放`() = runTest {
        val repo = FakeLinuxEnvRepository()
        val vm = LinuxEnvViewModel(repo)
        vm.onInstallClick()
        assertNull(vm.uiState.value.message, "op 返回 null = 成功：静默不弹消息")
        assertFalse(vm.uiState.value.busy)
        repo.uninstallResult = "失败文本"
        vm.onUninstallRequest()
        vm.onUninstallConfirm()
        assertEquals("失败文本", vm.uiState.value.message)
        vm.onMessageShown()
        assertNull(vm.uiState.value.message, "消费即清防重放")
    }
}
