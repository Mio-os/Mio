package com.mine.mio.feature.workenv

import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.core.model.WorkEnv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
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

// 工作环境独立容器动作专项单测（归属 WorkEnvDetailViewModel）：
// 安装/重装弹窗语义、链接校验、取消必关、状态流回填、卸载记账。
@OptIn(ExperimentalCoroutinesApi::class)
class WorkEnvContainerDialogTest {

    private val mainDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun loadedVm(envId: String = "env-1", linuxEnv: FakeLinuxEnvRepository): WorkEnvDetailViewModel {
        val repo = FakeWorkEnvRepository().apply { stored[envId] = WorkEnv(id = envId, name = "Python 容器") }
        return WorkEnvDetailViewModel(repo, FakeWorkEnvFileRepository(), linuxEnv)
    }

    @Test
    fun `首次点击安装_长按重装_弹窗标题与分流正确`() = runTest(mainDispatcher) {
        val linuxEnv = FakeLinuxEnvRepository()
        val vm = loadedVm("env-1", linuxEnv)
        vm.load("env-1")
        advanceUntilIdle()

        vm.onInstallClick()
        runCurrent()
        assertTrue(vm.uiState.value.showInstallDialog)
        assertFalse(vm.uiState.value.installIsReinstall)
        vm.onDialogDismiss()
        runCurrent()

        vm.onReinstallClick()
        runCurrent()
        assertTrue(vm.uiState.value.showInstallDialog)
        assertTrue(vm.uiState.value.installIsReinstall)
        assertEquals(linuxEnv.defaultContainerUrl, vm.uiState.value.installUrl)

        vm.onInstallUrlChange("https://example.com/new.tar.gz")
        vm.onInstallConfirm()
        advanceUntilIdle()
        assertEquals(listOf("env-1"), linuxEnv.reinstallCalls)
        assertEquals(listOf("https://example.com/new.tar.gz"), linuxEnv.reinstallUrls)
        assertTrue(linuxEnv.startInstallCalls.isEmpty())
        assertFalse(vm.uiState.value.showInstallDialog)
    }

    @Test
    fun `取消安装弹窗_必须关闭且不留安装动作`() = runTest(mainDispatcher) {
        val linuxEnv = FakeLinuxEnvRepository()
        val vm = loadedVm("env-1", linuxEnv)
        vm.load("env-1")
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
    fun `单工作环境容器状态投影与链接校验正确`() = runTest(mainDispatcher) {
        val linuxEnv = FakeLinuxEnvRepository().apply {
            containerPathResult = "/data/user/0/com.mine.mio/files/workenv/envs/env-1/rootfs"
        }
        val vm = loadedVm("env-1", linuxEnv)
        vm.load("env-1")
        advanceUntilIdle()

        assertFalse(vm.uiState.value.containerReady)
        assertEquals("/data/user/0/com.mine.mio/files/workenv/envs/env-1/rootfs", vm.uiState.value.containerPath)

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
        assertEquals(listOf("env-1"), linuxEnv.startInstallCalls)
        assertFalse(vm.uiState.value.showInstallDialog)

        linuxEnv.statusFlow.value = mapOf(
            "env-1" to LinuxEnvStatus.Installed(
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
        assertEquals(listOf("env-1"), linuxEnv.uninstallCalls)
    }
}
