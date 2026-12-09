package com.mine.mio.feature.workenv

import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.RootfsImageInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 全局共享容器工具链动作专项单测（已迁至 WorkEnvViewModel 列表页顶部）：
// 安装/重装弹窗语义、链接校验、取消必关、状态流回填、卸载记账。
@OptIn(ExperimentalCoroutinesApi::class)
class WorkEnvContainerDialogTest {

    private val mainDispatcher = StandardTestDispatcher()
    private val globalId = LinuxEnvRepository.GLOBAL_CONTAINER_ID

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: WorkEnvViewModel) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.toList(mutableListOf()) }
    }

    @Test
    fun `首次点击安装_长按重装_弹窗标题与分流正确`() = runTest(mainDispatcher) {
        val linuxEnv = FakeLinuxEnvRepository()
        val vm = WorkEnvViewModel(FakeWorkEnvRepository(), FakeWorkEnvFileRepository(), linuxEnv)
        subscribe(vm)
        advanceUntilIdle()

        vm.onInstallClick()
        runCurrent()
        assertTrue(vm.uiState.value.showInstallDialog)
        assertFalse(vm.uiState.value.installIsReinstall, "首次点击是「安装容器」不是重装")
        vm.onDialogDismiss()
        runCurrent()

        vm.onReinstallClick()
        runCurrent()
        assertTrue(vm.uiState.value.showInstallDialog, "长按必须弹重装弹窗")
        assertTrue(vm.uiState.value.installIsReinstall, "已有容器时长按 =「重装容器」")
        assertEquals(linuxEnv.defaultContainerUrl, vm.uiState.value.installUrl, "重装也预填官方链接")

        vm.onInstallUrlChange("https://example.com/new.tar.gz")
        vm.onInstallConfirm()
        advanceUntilIdle()
        assertEquals(listOf(globalId), linuxEnv.reinstallCalls, "重装走 reinstall(global)")
        assertEquals(listOf("https://example.com/new.tar.gz"), linuxEnv.reinstallUrls, "按弹窗里的链接重装")
        assertTrue(linuxEnv.startInstallCalls.isEmpty(), "重装不得走首次安装受理")
        assertFalse(vm.uiState.value.showInstallDialog)
    }

    @Test
    fun `取消安装弹窗_必须关闭且不留安装动作`() = runTest(mainDispatcher) {
        val linuxEnv = FakeLinuxEnvRepository()
        val vm = WorkEnvViewModel(FakeWorkEnvRepository(), FakeWorkEnvFileRepository(), linuxEnv)
        subscribe(vm)
        advanceUntilIdle()

        vm.onInstallClick()
        runCurrent()
        assertTrue(vm.uiState.value.showInstallDialog)
        vm.onDialogDismiss()
        runCurrent()
        assertFalse(vm.uiState.value.showInstallDialog)
        assertTrue(linuxEnv.startInstallCalls.isEmpty())
    }

    @Test
    fun `全局容器状态投影与链接校验正确`() = runTest(mainDispatcher) {
        val linuxEnv = FakeLinuxEnvRepository().apply {
            containerPathResult = "/data/user/0/com.mine.mio/files/workenv/container/rootfs"
        }
        val vm = WorkEnvViewModel(FakeWorkEnvRepository(), FakeWorkEnvFileRepository(), linuxEnv)
        subscribe(vm)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.containerReady)
        assertEquals("/data/user/0/com.mine.mio/files/workenv/container/rootfs", vm.uiState.value.containerPath)

        vm.onInstallClick()
        vm.onInstallUrlChange("   ")
        vm.onInstallConfirm()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.containerError != null)
        assertTrue(vm.uiState.value.showInstallDialog)
        assertTrue(linuxEnv.startInstallCalls.isEmpty())

        vm.onInstallUrlChange("ftp://example.com/x.tar.gz")
        vm.onInstallConfirm()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.containerError!!.contains("http"))
        assertTrue(linuxEnv.startInstallCalls.isEmpty())

        vm.onInstallUrlChange("https://example.com/ok.tar.gz")
        vm.onInstallConfirm()
        advanceUntilIdle()
        assertEquals(listOf(globalId), linuxEnv.startInstallCalls)
        assertFalse(vm.uiState.value.showInstallDialog)

        linuxEnv.statusFlow.value = mapOf(
            globalId to LinuxEnvStatus.Installed(
                image = RootfsImageInfo(
                    imageId = "alpine-3.24.2-aarch64",
                    displayName = "Alpine Linux 3.24.2（aarch64）",
                    version = "3.24.2",
                    abi = "aarch64",
                ),
            ),
        )
        runCurrent()
        assertTrue(vm.uiState.value.containerReady)

        vm.onUninstallContainer()
        advanceUntilIdle()
        assertEquals(listOf(globalId), linuxEnv.uninstallCalls)
    }
}
