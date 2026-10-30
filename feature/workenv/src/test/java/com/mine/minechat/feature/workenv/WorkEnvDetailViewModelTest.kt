package com.mine.minechat.feature.workenv

import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.feature.workenv.component.WorkEnvImportFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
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
 * [WorkEnvDetailViewModel] 契约单测（纯 JVM，仓库 fake = [WorkEnvTestFakes] 三件）。改名 300ms 防抖 ⇒ 虚拟时钟模式：
 * 类字段 StandardTestDispatcher 落 Main + runTest(mainDispatcher)；advanceTimeBy 边界排他
 * （恰在目标时刻的任务不执行）⇒ 防抖用例一律 299 断未落、+2 越界断已落、advanceUntilIdle 收尾。
 * 覆盖：load 未命中短路 / 防抖合并与切页签立即冲刷 / 空白回退原名 / 读取失败一次性提示 /
 * 面包屑寻址 / 导入计数与导出命名兜底 / 容器绑定读取投影与选中即落库。
 * writePendingExport 带 ContentResolver/Uri，Android 门内不测。
 * uiState 是 asStateFlow 直读（无 WhileSubscribed，免订阅）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkEnvDetailViewModelTest {

    private val mainDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun entry(name: String, relPath: String, isDirectory: Boolean) =
        WorkEnvFileEntry(name = name, relPath = relPath, isDirectory = isDirectory)

    @Test
    fun `load未命中数据字段保持默认不列目录`() = runTest(mainDispatcher) {
        val fileRepo = FakeWorkEnvFileRepository()
        val vm = WorkEnvDetailViewModel(FakeWorkEnvRepository(), fileRepo, FakeLinuxEnvRepository())
        vm.load("ghost")
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals("", s.envId, "getById 未命中：不半载入")
        assertEquals("", s.name)
        assertEquals(0L, s.createdAt)
        assertEquals(emptyList<WorkEnvFileEntry>(), s.entries)
        assertNull(s.errorText)
        assertTrue(fileRepo.listDirCalls.isEmpty(), "未命中短路：refreshDir 不触发")
        assertEquals(fileRepo.cap, s.capability, "能力档案独立协程拉取，与命中与否无关")
    }

    @Test
    fun `连续改名防抖静默后只落库一次`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "原名") }
        val vm = WorkEnvDetailViewModel(repo, FakeWorkEnvFileRepository(), FakeLinuxEnvRepository())
        vm.load("e1")
        advanceUntilIdle()
        vm.onNameChange("新名一")
        advanceTimeBy(200) // 防抖期内二次输入：取消旧计时重排
        vm.onNameChange("新名二")
        advanceTimeBy(299)
        assertTrue(repo.renames.isEmpty(), "距末次输入 299ms 未满防抖窗不落库")
        advanceTimeBy(2) // 301ms：advanceTimeBy 边界排他，须严格越过到期时刻任务才执行
        advanceUntilIdle()
        assertEquals(listOf("e1" to "新名二"), repo.renames, "300ms 静默合并：只落最后一次输入")
    }

    @Test
    fun `防抖期内切页签立即先冲改名`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "原名") }
        val vm = WorkEnvDetailViewModel(repo, FakeWorkEnvFileRepository(), FakeLinuxEnvRepository())
        vm.load("e1")
        advanceUntilIdle()
        vm.onNameChange("新名")
        advanceTimeBy(100)
        assertTrue(repo.renames.isEmpty(), "防抖窗内未到期")
        vm.onTabSelect(1)
        runCurrent()
        assertEquals(listOf("e1" to "新名"), repo.renames, "切页签 saveNow：立即冲刷不等防抖窗")
        assertEquals(1, vm.uiState.value.tab)
        advanceUntilIdle() // 最终冲刷：原防抖任务已取消，无事可做
        assertEquals(1, repo.renames.size, "原防抖任务已取消：不二次落库")
    }

    @Test
    fun `名字全空白防抖到期回退原名零落库`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "原名") }
        val vm = WorkEnvDetailViewModel(repo, FakeWorkEnvFileRepository(), FakeLinuxEnvRepository())
        vm.load("e1")
        advanceUntilIdle()
        vm.onNameChange("   ")
        advanceTimeBy(299)
        assertTrue(repo.renames.isEmpty(), "299ms 未到期")
        advanceTimeBy(2) // 301ms：越过排他边界，防抖任务已执行（ifBlank 回退原名短路）
        advanceUntilIdle()
        assertTrue(repo.renames.isEmpty(), "ifBlank 回退原名：与库内同名零调用")
        assertEquals("   ", vm.uiState.value.name, "输入框不回写（显示保持用户输入）")
    }

    @Test
    fun `读文件失败置一次性提示不开预览可清位`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "区") }
        val fileRepo = FakeWorkEnvFileRepository()
        val vm = WorkEnvDetailViewModel(repo, fileRepo, FakeLinuxEnvRepository())
        vm.load("e1")
        advanceUntilIdle()
        vm.onEntryClick(entry("a.txt", "a.txt", isDirectory = false))
        runCurrent()
        assertEquals("e1" to "a.txt", fileRepo.readTextCalls.single())
        assertEquals(R.string.workenv_read_failed, vm.uiState.value.errorText, "失败给可读文案不静默")
        assertNull(vm.uiState.value.preview, "失败不开预览弹层")
        vm.onErrorShown()
        assertNull(vm.uiState.value.errorText, "一次性提示消费即清防重放")
    }

    @Test
    fun `面包屑中间段与根寻址`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "区") }
        val fileRepo = FakeWorkEnvFileRepository()
        val vm = WorkEnvDetailViewModel(repo, fileRepo, FakeLinuxEnvRepository())
        vm.load("e1")
        advanceUntilIdle()
        vm.onEntryClick(entry("c", "a/b/c", isDirectory = true)) // 下钻最深
        runCurrent()
        assertEquals("a/b/c", vm.uiState.value.currentPath)
        fileRepo.listDirCalls.clear()
        vm.onBreadcrumbClick(1)
        runCurrent()
        assertEquals("a/b", vm.uiState.value.currentPath, "面包屑第 2 段（0 起）= 前 2 段拼路径")
        vm.onBreadcrumbClick(-1)
        runCurrent()
        assertEquals("", vm.uiState.value.currentPath, "index=-1 回容器根 /")
        assertEquals(listOf("e1" to "a/b", "e1" to ""), fileRepo.listDirCalls)
    }

    @Test
    fun `导入三中一败计数回调与导出命名兜底`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply { stored["e1"] = WorkEnv(id = "e1", name = "区") }
        val fileRepo = FakeWorkEnvFileRepository().apply { importFail += "bad" }
        val vm = WorkEnvDetailViewModel(repo, fileRepo, FakeLinuxEnvRepository())
        vm.load("e1")
        advanceUntilIdle()
        var result: Pair<Int, Int>? = null
        vm.onImportFiles(
            listOf(
                WorkEnvImportFile("ok1", byteArrayOf(1)),
                WorkEnvImportFile("ok2", byteArrayOf(2)),
                WorkEnvImportFile("bad", byteArrayOf(3)),
            ),
        ) { ok, fail -> result = ok to fail }
        advanceUntilIdle()
        assertEquals(2 to 1, result, "3 个 1 失败 → onResult(2,1)，Screen 据此拼 snackbar")
        assertEquals(3, fileRepo.importCalls.size)
        assertTrue(
            fileRepo.importCalls.all { it.first == "e1" && it.second == "workspace" },
            "落位当前目录（默认 = 容器视角的 workspace，即真实数据区）",
        )
        // 导出失败（工作区不存在/超 20MB）→ 回调 null
        var ready: String? = "unset"
        vm.onExportClick { ready = it }
        advanceUntilIdle()
        assertNull(ready, "exportZip=null → onReady(null)")
        // 导出成功且名称空白 → 兜底建议文件名
        repo.stored["e2"] = WorkEnv(id = "e2", name = "   ")
        fileRepo.exportZipBytes = byteArrayOf(1, 2, 3)
        vm.load("e2")
        advanceUntilIdle()
        var ready2: String? = "unset"
        vm.onExportClick { ready2 = it }
        advanceUntilIdle()
        assertEquals("workenv.zip", ready2, "名称空白走兜底名")
        assertEquals(listOf("e1", "e2"), fileRepo.exportZipCalls)
    }

    @Test
    fun `容器_状态与路径投影_安装走后台受理`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply {
            stored["e1"] = WorkEnv(id = "e1", name = "区")
        }
        val linuxEnv = FakeLinuxEnvRepository().apply {
            containerPathResult = "/data/user/0/com.mine.minechat/files/workenv/envs/e1/rootfs/root"
        }
        val vm = WorkEnvDetailViewModel(repo, FakeWorkEnvFileRepository(), linuxEnv)
        vm.load("e1")
        advanceUntilIdle()

        val loaded = vm.uiState.value
        assertTrue(loaded.containerStatus is com.mine.minechat.core.model.LinuxEnvStatus.NotInstalled, "新工作区 = 未装")
        assertFalse(loaded.containerReady)
        assertEquals(
            "/data/user/0/com.mine.minechat/files/workenv/envs/e1/rootfs/root",
            loaded.containerPath,
            "路径胶囊 = 本区 rootfs 绝对路径",
        )

        // 安装 = 打开弹窗（预填官方链接）→ 确认走后台受理
        vm.onInstallClick()
        assertTrue(vm.uiState.value.showInstallDialog, "点绑定容器行 = 打开安装弹窗")
        assertEquals(linuxEnv.defaultContainerUrl, vm.uiState.value.installUrl, "默认填充官方链接（实体文本）")
        vm.onInstallUrlChange("https://example.com/custom.tar.gz")
        vm.onInstallConfirm()
        advanceUntilIdle()
        assertEquals(listOf("e1"), linuxEnv.startInstallCalls, "安装走 startInstall 后台受理")
        assertEquals(listOf("https://example.com/custom.tar.gz"), linuxEnv.startInstallUrls, "自定义链接透传")
        assertTrue(linuxEnv.installCalls.isEmpty(), "不得走阻塞式 install")
        assertFalse(vm.uiState.value.showInstallDialog, "确认即关弹窗")

        // 状态流推进到已装 ⇒ containerReady 翻转
        linuxEnv.statusFlow.value = mapOf(
            "e1" to com.mine.minechat.core.model.LinuxEnvStatus.Installed(
                image = com.mine.minechat.core.model.RootfsImageInfo(
                    imageId = "alpine-3.24.2-aarch64",
                    displayName = "Alpine Linux 3.24.2（aarch64）",
                    version = "3.24.2",
                    abi = "aarch64",
                ),
            ),
        )
        runCurrent()
        assertTrue(vm.uiState.value.containerReady, "已装 ⇒「有」")

        // 卸载记账
        vm.onUninstallContainer()
        advanceUntilIdle()
        assertEquals(listOf("e1"), linuxEnv.uninstallCalls)
    }

    /** 用户报障：弹窗里点「开始下载」没反应。根因 = 前置不满足时静默 return（UI 上就是死按钮）。
     *  契约：**任何不满足都必须回可读错误**，且链接为空/非法时不得受理安装。 */
    @Test
    fun `安装确认_链接为空或非法必须回可读错误且不受理`() = runTest(mainDispatcher) {
        val repo = FakeWorkEnvRepository().apply {
            stored["e1"] = WorkEnv(id = "e1", name = "区")
        }
        val linuxEnv = FakeLinuxEnvRepository()
        val vm = WorkEnvDetailViewModel(repo, FakeWorkEnvFileRepository(), linuxEnv)
        vm.load("e1")
        advanceUntilIdle()

        // 空链接
        vm.onInstallClick()
        vm.onInstallUrlChange("   ")
        vm.onInstallConfirm()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.containerError != null, "空链接必须给可读错误，不得静默")
        assertTrue(vm.uiState.value.showInstallDialog, "校验失败时弹窗留着让用户改")
        assertTrue(linuxEnv.startInstallCalls.isEmpty(), "非法输入不得受理安装")

        // 非 http(s) 链接
        vm.onInstallUrlChange("ftp://example.com/x.tar.gz")
        vm.onInstallConfirm()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.containerError!!.contains("http"), "错误要点明协议要求")
        assertTrue(linuxEnv.startInstallCalls.isEmpty())

        // 合法链接 ⇒ 受理 + 关弹窗
        vm.onInstallUrlChange("https://example.com/ok.tar.gz")
        vm.onInstallConfirm()
        advanceUntilIdle()
        assertEquals(listOf("e1"), linuxEnv.startInstallCalls)
        assertFalse(vm.uiState.value.showInstallDialog)
    }
}
