package com.mine.mio.feature.datamanage

import com.mine.mio.core.domain.repository.DataBackupRepository
import com.mine.mio.core.model.DataBackupEstimate
import com.mine.mio.core.model.DataBackupInspection
import com.mine.mio.core.model.DataBackupManifest
import com.mine.mio.core.model.DataBackupProgress
import com.mine.mio.core.model.DataBackupResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

// DataManageViewModel 的 JVM 契约单测：refresh / dismissDialog 守卫 / 导出取消 / 一次性消费。
@OptIn(ExperimentalCoroutinesApi::class)
class DataManageViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeDataBackupRepository : DataBackupRepository {
        var estimateBytes: Long = 0
        var estimateError: Throwable? = null
        val cancels = mutableListOf<Int>()
        var exportCalls: Int = 0
        var inspectCalls: Int = 0
        var importCalls: Int = 0
        var exportGate: CompletableDeferred<Unit>? = null
        var exportHandler: (suspend () -> DataBackupResult)? = null
        var inspectGate: CompletableDeferred<Unit>? = null
        var exportResult: DataBackupResult = DataBackupResult.Exported(2048L)
        var inspectResult: DataBackupInspection = DataBackupInspection(
            manifest = DataBackupManifest(device = "test-device"),
            formatVersion = 3,
        )
        var importResult: DataBackupResult = DataBackupResult.NeedsRestart("恢复完成")

        override suspend fun estimate(): DataBackupEstimate {
            estimateError?.let { throw it }
            return DataBackupEstimate(totalBytes = estimateBytes, sections = emptyList())
        }

        override suspend fun inspect(input: InputStream): DataBackupInspection {
            inspectCalls++
            inspectGate?.await()
            return inspectResult
        }

        override suspend fun exportTo(output: OutputStream, onProgress: (DataBackupProgress) -> Unit): DataBackupResult {
            exportCalls++
            exportHandler?.let { return it() }
            exportGate?.await()
            return exportResult
        }

        override suspend fun importFrom(input: InputStream, onProgress: (DataBackupProgress) -> Unit): DataBackupResult {
            importCalls++
            return importResult
        }

        override fun cancel() { cancels += 1 }
    }

    @Test
    fun `刷新后显示估算并结束加载`() = runTest {
        val repo = FakeDataBackupRepository().apply {
            estimateBytes = 1234
        }
        val vm = DataManageViewModel(repo)
        vm.refresh()
        val s = vm.uiState.value
        assertFalse(s.loading, "init 已 refresh 过，二次 refresh 同样收口 loading")
        assertEquals(1234L, s.estimateBytes)
        assertNull(s.error)
    }

    @Test
    fun `refresh失败保旧估算错误可读`() = runTest {
        val repo = FakeDataBackupRepository().apply { estimateBytes = 1000 }
        val vm = DataManageViewModel(repo)
        assertEquals(1000L, vm.uiState.value.estimateBytes)
        repo.estimateError = RuntimeException("boom")
        vm.refresh()
        assertEquals("boom", vm.uiState.value.error, "失败文本进 error（runCatching 兜底不崩）")
        assertEquals(1000L, vm.uiState.value.estimateBytes, "失败保留上次估算（不闪回 0）")
    }

    @Test
    fun `dismissDialog进度禁关预览全清`() = runTest {
        val vm = DataManageViewModel(FakeDataBackupRepository())
        vm.setModeForTest(DataManageMode.Progress)
        vm.dismissDialog()
        assertEquals(DataManageMode.Progress, vm.uiState.value.mode, "进度中禁关（防误触中断操作）")
        vm.setModeForTest(DataManageMode.ImportPreview)
        vm.dismissDialog()
        val s = vm.uiState.value
        assertEquals(DataManageMode.Idle, s.mode)
        assertNull(s.inspection, "预览数据随弹窗清空")
        assertNull(s.error)
    }

    @Test
    fun `导出进确认弹窗清错取消走仓库`() = runTest {
        val repo = FakeDataBackupRepository().apply { estimateError = RuntimeException("先错一下") }
        val vm = DataManageViewModel(repo)
        assertEquals("先错一下", vm.uiState.value.error)
        vm.onExportClick()
        assertEquals(DataManageMode.ExportConfirm, vm.uiState.value.mode)
        assertNull(vm.uiState.value.error, "进弹窗清错")
        vm.cancelOperation()
        assertEquals(1, repo.cancels.size, "取消先通知仓库（导入一旦进关库段不可取消的约定在仓库侧）")
        val s = vm.uiState.value
        assertEquals(DataManageMode.Idle, s.mode)
        assertEquals(DataManageOperation.None, s.operation)
    }

    @Test
    fun `错误一次性消费`() = runTest {
        val repo = FakeDataBackupRepository().apply { estimateError = RuntimeException("e1") }
        val vm = DataManageViewModel(repo)
        assertEquals("e1", vm.uiState.value.error)
        vm.consumeError()
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `活动操作进行中拒绝并发导出导入请求`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repo = FakeDataBackupRepository().apply { exportGate = gate }
        val vm = DataManageViewModel(repo, ioDispatcher = UnconfinedTestDispatcher(testScheduler))

        vm.exportToStream { ByteArrayOutputStream() }
        assertEquals(DataManageMode.Progress, vm.uiState.value.mode)
        assertEquals(1, repo.exportCalls)

        // 进行中再次触发导出/解析/确认导入必须全部拦截
        vm.exportToStream { ByteArrayOutputStream() }
        vm.onImportPickedStream("content://backup/dup.zip") { ByteArrayInputStream(byteArrayOf(1)) }
        vm.confirmImportStream { ByteArrayInputStream(byteArrayOf(1)) }
        assertEquals(1, repo.exportCalls)
        assertEquals(0, repo.inspectCalls)
        assertEquals(0, repo.importCalls)
        assertEquals(DataManageMode.Progress, vm.uiState.value.mode)

        gate.complete(Unit)
        runCurrent()
        assertEquals(DataManageMode.Idle, vm.uiState.value.mode)
        assertEquals(2048L, vm.uiState.value.exportedBytes)
    }

    @Test
    fun `意外结果必须退出Progress进入可关闭态`() = runTest {
        val repo = FakeDataBackupRepository().apply {
            exportResult = DataBackupResult.NeedsRestart("意外的重启返回")
            importResult = DataBackupResult.Exported(512L)
        }
        val vm = DataManageViewModel(repo, ioDispatcher = UnconfinedTestDispatcher(testScheduler))

        vm.exportToStream { ByteArrayOutputStream() }
        assertEquals(DataManageMode.Idle, vm.uiState.value.mode, "导出收到 NeedsRestart 也必须退出 Progress")
        assertEquals(DataManageOperation.None, vm.uiState.value.operation)
        assertEquals("意外的重启返回", vm.uiState.value.error)

        vm.confirmImportStream { ByteArrayInputStream(byteArrayOf(1)) }
        assertEquals(DataManageMode.Idle, vm.uiState.value.mode, "恢复收到 Exported 也必须退出 Progress")
        assertEquals(DataManageOperation.None, vm.uiState.value.operation)
        assertNotNull(vm.uiState.value.error)
    }

    @Test
    fun `导入文件URI由ViewModel持有并在确认导入时复用和清理`() = runTest {
        val repo = FakeDataBackupRepository()
        val vm = DataManageViewModel(repo, ioDispatcher = UnconfinedTestDispatcher(testScheduler))

        vm.onImportPickedStream("content://backup/2026.zip") { ByteArrayInputStream(byteArrayOf(1, 2)) }
        assertEquals(DataManageMode.ImportPreview, vm.uiState.value.mode)
        assertEquals("content://backup/2026.zip", vm.pendingImportUriKey, "屏幕旋转重建后 VM 仍保留已选 URI")

        var confirmedKey: String? = null
        vm.confirmPickedImportStream { uriKey ->
            confirmedKey = uriKey
            ByteArrayInputStream(byteArrayOf(1, 2))
        }
        assertEquals("content://backup/2026.zip", confirmedKey)
        assertEquals(DataManageMode.Restart, vm.uiState.value.mode)
        assertNull(vm.pendingImportUriKey, "确认导入结束后清理已选 URI")
    }

    @Test
    fun `已取消旧任务延迟抛CancellationException不得破坏新任务的Progress与pickedImportUri`() = runTest {
        val releaseJob1Unwind = CompletableDeferred<Unit>()
        val job2InspectGate = CompletableDeferred<Unit>()
        val repo = FakeDataBackupRepository().apply {
            exportHandler = {
                withContext(NonCancellable) { releaseJob1Unwind.await() }
                throw CancellationException("late unwind from job1")
            }
            inspectGate = job2InspectGate
        }
        val vm = DataManageViewModel(repo, ioDispatcher = UnconfinedTestDispatcher(testScheduler))

        // 1) 启动 job1 并取消（job1 仍在底层阻塞等待退出）
        vm.exportToStream { ByteArrayOutputStream() }
        assertEquals(DataManageMode.Progress, vm.uiState.value.mode)
        vm.cancelOperation()
        assertEquals(DataManageMode.Idle, vm.uiState.value.mode)

        // 2) 立即启动 job2（解析导入文件）
        vm.onImportPickedStream("content://backup/job2.zip") { ByteArrayInputStream(byteArrayOf(1)) }
        assertEquals(DataManageMode.Progress, vm.uiState.value.mode)
        assertEquals(DataManageOperation.Import, vm.uiState.value.operation)
        assertEquals("content://backup/job2.zip", vm.pendingImportUriKey)

        // 3) 放行旧 job1 抛 CancellationException 退出：不得覆盖 job2 的状态或清掉 job2 的 URI
        releaseJob1Unwind.complete(Unit)
        runCurrent()
        assertEquals(DataManageMode.Progress, vm.uiState.value.mode, "旧 job1 退出不得把新 job2 的 Progress 重置成 Idle")
        assertEquals(DataManageOperation.Import, vm.uiState.value.operation)
        assertEquals("content://backup/job2.zip", vm.pendingImportUriKey, "旧 job1 退出不得清空新 job2 的 pickedImportUri")

        // 4) 放行 job2 正常完成进入预览
        job2InspectGate.complete(Unit)
        runCurrent()
        assertEquals(DataManageMode.ImportPreview, vm.uiState.value.mode)
        assertEquals("content://backup/job2.zip", vm.pendingImportUriKey)
    }
}
