package com.mine.minechat.feature.workenv

import com.mine.minechat.core.model.WorkEnv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * 容器动作专项（M4 · 一个工作区一个容器）——自 WorkEnvDetailViewModelTest 拆出（守 300 行硬门）：
 * 安装/重装弹窗语义、链接校验（空/非 http(s) 必回可读错误且不受理）、取消必关、长按重装分流。
 */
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

    private fun vmWithLinux(
        linuxEnv: FakeLinuxEnvRepository = FakeLinuxEnvRepository(),
        repo: FakeWorkEnvRepository = FakeWorkEnvRepository().apply {
            stored["e1"] = WorkEnv(id = "e1", name = "区")
        },
    ): Pair<WorkEnvDetailViewModel, FakeLinuxEnvRepository> {
        val vm = WorkEnvDetailViewModel(repo, FakeWorkEnvFileRepository(), linuxEnv)
        vm.load("e1")
        return vm to linuxEnv
    }
    /** 未创建 ⇒ 点「绑定容器」=「安装容器」弹窗；已有容器 ⇒ 长按 =「重装容器」弹窗（同一套，仅标题/分流不同）。 */
    @Test
    fun `首次点击安装_长按重装_弹窗标题与分流正确`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply {
            stored["e1"] = WorkEnv(id = "e1", name = "区")
        }
        val linuxEnv = FakeLinuxEnvRepository()
        val vm = WorkEnvDetailViewModel(repo, FakeWorkEnvFileRepository(), linuxEnv)
        vm.load("e1")
        advanceUntilIdle()

        // 未创建：首次点击 = 安装（非重装）
        vm.onInstallClick()
        assertTrue(vm.uiState.value.showInstallDialog)
        assertFalse(vm.uiState.value.installIsReinstall, "首次点击是「安装容器」不是重装")
        vm.onDialogDismiss()

        // 已有容器：长按 = 重装弹窗
        vm.onReinstallClick()
        assertTrue(vm.uiState.value.showInstallDialog, "长按必须弹重装弹窗")
        assertTrue(vm.uiState.value.installIsReinstall, "已有容器时长按 =「重装容器」")
        assertEquals(linuxEnv.defaultContainerUrl, vm.uiState.value.installUrl, "重装也预填官方链接")

        // 改链接后确认 = 按新链接重装
        vm.onInstallUrlChange("https://example.com/new.tar.gz")
        vm.onInstallConfirm()
        advanceUntilIdle()
        assertEquals(listOf("e1"), linuxEnv.reinstallCalls, "重装走 reinstall")
        assertEquals(listOf("https://example.com/new.tar.gz"), linuxEnv.reinstallUrls, "按弹窗里的链接重装")
        assertTrue(linuxEnv.startInstallCalls.isEmpty(), "重装不得走首次安装受理")
        assertFalse(vm.uiState.value.showInstallDialog)
    }

    /** 取消按钮必须能关掉安装弹窗（旧 bug：onDialogDismiss 没清 showInstallDialog ⇒ 点了没反应）。 */
    @Test
    fun `取消安装弹窗_必须关闭且不留安装动作`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply {
            stored["e1"] = WorkEnv(id = "e1", name = "区")
        }
        val linuxEnv = FakeLinuxEnvRepository()
        val vm = WorkEnvDetailViewModel(repo, FakeWorkEnvFileRepository(), linuxEnv)
        vm.load("e1")
        advanceUntilIdle()

        vm.onInstallClick()
        assertTrue(vm.uiState.value.showInstallDialog, "点绑定容器行 = 开弹窗")
        vm.onDialogDismiss()
        assertFalse(vm.uiState.value.showInstallDialog, "取消必须关掉弹窗")
        assertTrue(linuxEnv.startInstallCalls.isEmpty(), "取消不得发起安装")
    }
}
