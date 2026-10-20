package com.mine.minechat.feature.workenv

import com.mine.minechat.core.domain.repository.LinuxEnvRepository
import com.mine.minechat.core.model.AddContainerResult
import com.mine.minechat.core.model.ContainerInfo
import com.mine.minechat.core.model.ContainerState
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
 * [LinuxEnvViewModel] 契约单测（纯 JVM，仓库 fake，M3 多容器形态）：容器流原样投影 +
 * 添加一条龙（登记成功即自动 install）+ busyIds 按容器隔离防重入 + 卸载/删除确认分流 +
 * 空输回退默认链接 + 结果文本进 snackbar 一次性消费。
 * 仓库契约：失败 = 可读文本返回、绝不抛业务异常 ⇒ VM 无 try/catch，fake 同语义。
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
        override val containers = MutableStateFlow<List<ContainerState>>(emptyList())
        override val defaultContainerUrl = "https://dl-cdn.invalid/alpine.tar.gz"
        val addCalls = mutableListOf<Pair<String, String>>()
        val installCalls = mutableListOf<String>()
        val uninstallCalls = mutableListOf<String>()
        val removeCalls = mutableListOf<String>()
        var addError: String? = null
        var installError: String? = null
        var installGate: CompletableDeferred<Unit>? = null
        override suspend fun addContainer(url: String, sha256: String): AddContainerResult {
            addCalls += url to sha256
            return AddContainerResult(
                error = addError,
                container = if (addError == null) {
                    ContainerInfo(imageId = "custom-new", displayName = "新容器", url = url, sha256 = sha256)
                } else {
                    null
                },
            )
        }
        override suspend fun install(imageId: String): String? {
            installCalls += imageId
            installGate?.await()
            return installError
        }
        override suspend fun reinstall(imageId: String): String? = TODO()
        override suspend fun uninstall(imageId: String): String? {
            uninstallCalls += imageId
            return null
        }
        override suspend fun removeContainer(imageId: String): String? {
            removeCalls += imageId
            return null
        }
        override suspend fun imageInfo(imageId: String): RootfsImageInfo? = TODO()
    }

    private fun containerState(id: String) = ContainerState(
        info = ContainerInfo(imageId = id, displayName = id, url = "https://example.invalid/$id.tar.gz"),
        status = LinuxEnvStatus.NotInstalled,
    )

    @Test
    fun `容器流原样投影`() = runTest {
        val repo = FakeLinuxEnvRepository()
        val vm = LinuxEnvViewModel(repo)
        repo.containers.value = listOf(containerState("a"), containerState("b"))
        assertEquals(2, vm.uiState.value.containers.size)
        assertEquals("a", vm.uiState.value.containers.first().info.imageId)
    }

    @Test
    fun `添加一条龙_登记成功即自动安装_空输回退默认链接`() = runTest {
        val repo = FakeLinuxEnvRepository()
        val vm = LinuxEnvViewModel(repo)
        vm.onAddClick()
        vm.onAddConfirm() // URL 留空：回退 defaultContainerUrl
        runCurrent()
        assertEquals(listOf("https://dl-cdn.invalid/alpine.tar.gz" to ""), repo.addCalls)
        assertEquals(1, repo.installCalls.size, "登记成功即自动安装")
        assertFalse(vm.uiState.value.showAddDialog)
        assertNull(vm.uiState.value.message, "全链成功静默")
        // 登记失败 = 不 install、错误进 message、弹窗仍关（登记保留与否归仓库）
        repo.addError = "该链接已添加过"
        vm.onAddClick()
        vm.onAddUrlChange("https://example.com/x.tar.gz")
        vm.onAddConfirm()
        runCurrent()
        assertEquals("该链接已添加过", vm.uiState.value.message)
        assertEquals(1, repo.installCalls.size, "登记失败不触发安装")
        vm.onMessageShown()
        assertNull(vm.uiState.value.message)
    }

    @Test
    fun `单容器防重入_异容器不拦`() = runTest {
        val repo = FakeLinuxEnvRepository()
        val gate = CompletableDeferred<Unit>()
        repo.installGate = gate
        val vm = LinuxEnvViewModel(repo)
        vm.onInstallClick("a")
        vm.onInstallClick("a")
        assertEquals(listOf("a"), repo.installCalls, "同容器在飞：第二次直接 return")
        assertTrue("a" in vm.uiState.value.busyIds)
        vm.onInstallClick("b") // 异容器不拦
        assertEquals(listOf("a", "b"), repo.installCalls)
        gate.complete(Unit)
        runCurrent()
        assertTrue(vm.uiState.value.busyIds.isEmpty(), "调用返回后按容器复位")
    }

    @Test
    fun `卸载确认与删除确认分流`() = runTest {
        val repo = FakeLinuxEnvRepository()
        val vm = LinuxEnvViewModel(repo)
        val custom = containerState("custom-1").info
        vm.onUninstallRequest(custom)
        assertEquals("custom-1", vm.uiState.value.confirmTarget?.imageId)
        assertFalse(vm.uiState.value.confirmRemove, "卸载腿：confirmRemove=false")
        vm.onConfirmDismiss()
        assertNull(vm.uiState.value.confirmTarget)
        vm.onRemoveRequest(custom)
        assertTrue(vm.uiState.value.confirmRemove, "删除腿：confirmRemove=true")
        vm.onConfirmYes()
        runCurrent()
        assertEquals(listOf("custom-1"), repo.removeCalls, "confirmRemove=true 走 removeContainer")
        assertTrue(repo.uninstallCalls.isEmpty())
        // 卸载腿
        val builtin = containerState("alpine-3.24.2-aarch64").info
        vm.onUninstallRequest(builtin)
        vm.onConfirmYes()
        runCurrent()
        assertEquals(listOf("alpine-3.24.2-aarch64"), repo.uninstallCalls)
        assertEquals(1, repo.removeCalls.size, "卸载腿不触发删除")
    }

    @Test
    fun `安装失败错误文本进消息可清位`() = runTest {
        val repo = FakeLinuxEnvRepository().apply { installError = "安装失败：全部 1 个镜像源均失败" }
        val vm = LinuxEnvViewModel(repo)
        vm.onInstallClick("a")
        runCurrent()
        assertEquals("安装失败：全部 1 个镜像源均失败", vm.uiState.value.message)
        vm.onMessageShown()
        assertNull(vm.uiState.value.message, "消费即清防重放")
    }
}
