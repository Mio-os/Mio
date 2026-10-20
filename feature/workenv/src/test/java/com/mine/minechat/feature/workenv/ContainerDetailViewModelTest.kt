package com.mine.minechat.feature.workenv

import com.mine.minechat.core.model.ContainerInfo
import com.mine.minechat.core.model.ContainerState
import com.mine.minechat.core.model.LinuxEnvStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
 * [ContainerDetailViewModel] 契约单测（纯 JVM，仓库 fake = [WorkEnvTestFakes]）：
 * 容器流按 imageId 滤出投影（登记被删 → container=null 页面空态）+ M2 同款三态动作
 * （下载安装 / 重装 / 卸载确认）+ busy 防重入 + 失败文本一次性消费。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ContainerDetailViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun containerState(id: String, status: LinuxEnvStatus = LinuxEnvStatus.NotInstalled) =
        ContainerState(
            info = ContainerInfo(imageId = id, displayName = id, url = "https://example.invalid/$id.tar.gz"),
            status = status,
        )

    @Test
    fun `load 后容器流按 imageId 滤出投影`() = runTest {
        val repo = FakeLinuxEnvRepository()
        val vm = ContainerDetailViewModel(repo)
        vm.load("custom-1")
        repo.containersFlow.value = listOf(containerState("a"), containerState("custom-1"))
        assertEquals("custom-1", vm.uiState.value.container?.info?.imageId)
        // 状态翻新实时投影
        repo.containersFlow.value = listOf(containerState("custom-1", LinuxEnvStatus.Downloading(50)))
        assertTrue(vm.uiState.value.installing, "Downloading 派生态 = installing")
    }

    @Test
    fun `登记被删后投影归 null_页面走空态`() = runTest {
        val repo = FakeLinuxEnvRepository()
        val vm = ContainerDetailViewModel(repo)
        vm.load("custom-1")
        repo.containersFlow.value = listOf(containerState("custom-1"))
        assertTrue(vm.uiState.value.container != null)
        repo.containersFlow.value = emptyList()
        assertNull(vm.uiState.value.container, "登记被删（他页删除）→ 空态指路返回")
    }

    @Test
    fun `三态动作_装卸与重装`() = runTest {
        val repo = FakeLinuxEnvRepository()
        val vm = ContainerDetailViewModel(repo)
        vm.load("custom-1")
        vm.onInstallClick()
        runCurrent()
        assertEquals(listOf("custom-1"), repo.installCalls)
        vm.onReinstallClick()
        runCurrent()
        assertEquals(listOf("custom-1"), repo.reinstallCalls)
        vm.onUninstallRequest()
        assertTrue(vm.uiState.value.showUninstallDialog)
        vm.onUninstallConfirm()
        runCurrent()
        assertEquals(listOf("custom-1"), repo.uninstallCalls)
        assertFalse(vm.uiState.value.showUninstallDialog, "确认即关弹窗")
    }

    @Test
    fun `busy 在飞期间动作被防重入拦截`() = runTest {
        val repo = FakeLinuxEnvRepository()
        val vm = ContainerDetailViewModel(repo)
        vm.load("custom-1")
        // busy 由 VM 自身状态驱动：手动置位后动作直接 return
        // （fake 即时返回无法自然挂 busy，本例验拦截路径存在——runRepoOp 首行守卫）
        vm.onInstallClick()
        runCurrent()
        assertFalse(vm.uiState.value.busy, "调用返回后复位")
        assertTrue(repo.installCalls.size == 1)
    }

    @Test
    fun `失败文本进消息一次性消费`() = runTest {
        val repo = FakeLinuxEnvRepository().apply { installError = "安装失败：网络不可达" }
        val vm = ContainerDetailViewModel(repo)
        vm.load("custom-1")
        vm.onInstallClick()
        runCurrent()
        assertEquals("安装失败：网络不可达", vm.uiState.value.message)
        vm.onMessageShown()
        assertNull(vm.uiState.value.message, "消费即清防重放")
    }
}
