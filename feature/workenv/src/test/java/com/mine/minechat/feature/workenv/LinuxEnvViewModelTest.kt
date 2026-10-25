package com.mine.minechat.feature.workenv

import com.mine.minechat.core.model.AddContainerResult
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
 * [LinuxEnvViewModel] 契约单测（纯 JVM，仓库 fake = [WorkEnvTestFakes]，用户修正后形态）：
 * 添加弹窗**打开即预填默认链接实体文本**（换镜像 = 全删再输；无空输回退——列表只出现显式添加的条目）
 * + 三点弹层唯二动作（重装 / 删除确认）+ busyIds 防重入。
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

    private fun containerState(id: String) = ContainerState(
        info = ContainerInfo(imageId = id, displayName = id, url = "https://example.invalid/$id.tar.gz"),
        status = LinuxEnvStatus.NotInstalled,
    )

    @Test
    fun `打开添加弹窗即预填默认链接实体文本`() = runTest {
        val repo = FakeLinuxEnvRepository()
        val vm = LinuxEnvViewModel(repo)
        vm.onAddClick()
        val s = vm.uiState.value
        assertTrue(s.showAddDialog)
        assertEquals(repo.defaultContainerUrl, s.addUrl, "预填 = 实体文本（非 placeholder）")
        assertTrue(s.canAdd, "预填即有内容可提交")
        // 全删换自己的镜像：canAdd 随文本归零——无空输回退暗门
        vm.onAddUrlChange("")
        assertFalse(vm.uiState.value.canAdd, "清空即不可提交（无隐式回退）")
        vm.onAddUrlChange("https://example.com/my.tar.gz")
        assertTrue(vm.uiState.value.canAdd)
    }

    @Test
    fun `添加一条龙_按框内文本登记并后台发车_弹窗立即关`() = runTest {
        val repo = FakeLinuxEnvRepository().apply {
            addResult = AddContainerResult(
                container = ContainerInfo(imageId = "custom-new", displayName = "新容器", url = "u"),
            )
        }
        val vm = LinuxEnvViewModel(repo)
        vm.onAddClick()
        vm.onAddUrlChange("https://example.com/my.tar.gz")
        vm.onAddSha256Change("ab12")
        vm.onAddConfirm()
        runCurrent()
        assertEquals(listOf("https://example.com/my.tar.gz" to "ab12"), repo.addCalls)
        // 2026-10-25 修：安装走后台受理（startInstall），不再在关弹窗前 await 整条安装链
        assertEquals(listOf("custom-new"), repo.startInstallCalls, "登记成功即后台发车")
        assertTrue(repo.installCalls.isEmpty(), "确认路径不得再走阻塞式 install（那会让弹窗挂到装完）")
        assertFalse(vm.uiState.value.showAddDialog, "登记完成即关弹窗——不等安装")
        assertNull(vm.uiState.value.message, "全链成功静默")
        // 再次打开 = 重新预填默认（上次输入不残留）
        vm.onAddClick()
        assertEquals(repo.defaultContainerUrl, vm.uiState.value.addUrl)
        assertEquals("", vm.uiState.value.addSha256, "sha256 每次打开重置")
    }

    /** 用户报障本体：确认后弹窗必须立刻关——即便安装（后台）尚未开始/完成。 */
    @Test
    fun `确认后不等安装_弹窗立刻关`() = runTest {
        val repo = FakeLinuxEnvRepository().apply {
            addResult = AddContainerResult(
                container = ContainerInfo(imageId = "custom-new", displayName = "新", url = "u"),
            )
        }
        val vm = LinuxEnvViewModel(repo)
        vm.onAddClick()
        vm.onAddConfirm()
        runCurrent()
        assertFalse(vm.uiState.value.showAddDialog)
        // 后台受理是一次性非阻塞调用：返回即完成，无人等待下载结果
        assertEquals(listOf("custom-new"), repo.startInstallCalls)
    }

    /** 登记失败 = 弹窗留着让用户改（错误进 snackbar），且绝不发车。 */
    @Test
    fun `登记失败_弹窗留住且不发车`() = runTest {
        val repo = FakeLinuxEnvRepository().apply {
            addResult = AddContainerResult(error = "该链接已添加过")
        }
        val vm = LinuxEnvViewModel(repo)
        vm.onAddClick()
        vm.onAddConfirm()
        runCurrent()
        assertTrue(vm.uiState.value.showAddDialog, "登记失败保留弹窗（改 URL 再试）")
        assertEquals("该链接已添加过", vm.uiState.value.message)
        assertTrue(repo.startInstallCalls.isEmpty(), "登记失败不发车")
    }

    /** 后台安装失败回流到列表页 snackbar（发起方 VM 可能已销毁，失败只能经仓库流回来）。 */
    @Test
    fun `后台安装失败经失败流回到消息且只内联一次`() = runTest {
        val repo = FakeLinuxEnvRepository().apply {
            addResult = AddContainerResult(
                container = ContainerInfo(imageId = "custom-new", displayName = "新", url = "u"),
            )
            startInstallAccepts = true
        }
        val vm = LinuxEnvViewModel(repo)
        vm.onAddClick()
        vm.onAddConfirm()
        runCurrent()
        repo.failuresFlow.value = mapOf("custom-new" to "安装失败：全部 1 个镜像源均失败")
        runCurrent()
        assertEquals("安装失败：全部 1 个镜像源均失败", vm.uiState.value.message)
        assertTrue(repo.failuresFlow.value.isEmpty(), "展示即从仓库流清除，防重放")
        vm.onMessageShown()
        assertNull(vm.uiState.value.message)
    }

    @Test
    fun `三点唯二动作_重装与删除确认分流`() = runTest {
        val repo = FakeLinuxEnvRepository()
        val vm = LinuxEnvViewModel(repo)
        vm.onReinstallClick("custom-1")
        runCurrent()
        assertEquals(listOf("custom-1"), repo.reinstallCalls)
        assertTrue(repo.installCalls.isEmpty() && repo.removeCalls.isEmpty(), "列表页装/删直通道外无旁路")

        vm.onRemoveRequest(containerState("custom-1").info)
        assertEquals("custom-1", vm.uiState.value.confirmTarget?.imageId)
        vm.onConfirmDismiss()
        assertNull(vm.uiState.value.confirmTarget, "取消即关确认")
        assertTrue(repo.removeCalls.isEmpty(), "未确认不删")

        vm.onRemoveRequest(containerState("custom-1").info)
        vm.onConfirmYes()
        runCurrent()
        assertEquals(listOf("custom-1"), repo.removeCalls, "确认走 removeContainer（删树 + 删登记）")
    }

    @Test
    fun `容器流原样投影`() = runTest {
        val repo = FakeLinuxEnvRepository()
        val vm = LinuxEnvViewModel(repo)
        repo.containersFlow.value = listOf(containerState("a"), containerState("b"))
        assertEquals(2, vm.uiState.value.containers.size)
        assertEquals("a", vm.uiState.value.containers.first().info.imageId)
    }
}
