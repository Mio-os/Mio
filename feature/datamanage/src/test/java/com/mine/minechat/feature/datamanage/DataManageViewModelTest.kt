package com.mine.minechat.feature.datamanage

import com.mine.minechat.core.domain.repository.DataBackupRepository
import com.mine.minechat.core.model.DataBackupEstimate
import com.mine.minechat.core.model.DataBackupInspection
import com.mine.minechat.core.model.DataBackupPeek
import com.mine.minechat.core.model.DataBackupProgress
import com.mine.minechat.core.model.DataBackupResult
import com.mine.minechat.core.model.RestoreReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.InputStream
import java.io.OutputStream

/**
 * [DataManageViewModel] JVM 子集契约单测（仓库 fake）：refresh（估算落位 / 成功报告过滤 /
 * 失败保旧值）、dismissDialog（进度禁关 / 预览全清）、导出入口与取消、一次性消费。
 * export/onImportPicked/confirmImport/inspect/submitImportPassphrase 带 ContentResolver/Uri，
 * Android 门内不测——Progress/ImportPreview 态只能经它们进入，故反射戳 _uiState 模式位专测守卫。
 * uiState 是 asStateFlow 直读（无 WhileSubscribed，免订阅）。
 */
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
        var report: RestoreReport? = null
        val cancels = mutableListOf<Int>()
        override suspend fun estimate(): DataBackupEstimate {
            estimateError?.let { throw it }
            return DataBackupEstimate(totalBytes = estimateBytes, sections = emptyList())
        }
        override suspend fun peek(input: InputStream): DataBackupPeek = TODO()
        override suspend fun inspect(input: InputStream, passphrase: String?): DataBackupInspection = TODO()
        override suspend fun exportTo(output: OutputStream, passphrase: String?, onProgress: (DataBackupProgress) -> Unit): DataBackupResult = TODO()
        override suspend fun importFrom(input: InputStream, passphrase: String?, onProgress: (DataBackupProgress) -> Unit): DataBackupResult = TODO()
        override fun cancel() { cancels += 1 }
        override fun lastRestoreReport(): RestoreReport? = report
    }

    /** Progress/ImportPreview 只能经 Android 门内方法进入；反射戳 _uiState 模式位专测 dismissDialog 守卫。 */
    @Suppress("UNCHECKED_CAST")
    private fun DataManageViewModel.setModeForTest(mode: DataManageMode) {
        val field = DataManageViewModel::class.java.getDeclaredField("_uiState")
        field.isAccessible = true
        (field.get(this) as MutableStateFlow<DataManageUiState>).value = uiState.value.copy(mode = mode)
    }

    @Test
    fun `refresh估算落位成功报告被过滤`() = runTest {
        val repo = FakeDataBackupRepository().apply {
            estimateBytes = 1234
            report = RestoreReport(status = "success", message = "对账一致", timestamp = 1L)
        }
        val vm = DataManageViewModel(repo)
        vm.refresh()
        val s = vm.uiState.value
        assertFalse(s.loading, "init 已 refresh 过，二次 refresh 同样收口 loading")
        assertEquals(1234L, s.estimateBytes)
        assertNull(s.lastReport, "success 报告不上页面（只展示非 success）")
        assertNull(s.error)
    }

    @Test
    fun `partial报告保留进页面`() = runTest {
        val repo = FakeDataBackupRepository().apply {
            report = RestoreReport(status = "partial", message = "部分回滚", timestamp = 2L)
        }
        val vm = DataManageViewModel(repo)
        assertEquals(repo.report, vm.uiState.value.lastReport, "非 success 报告原样透出")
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
        assertNull(s.message)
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
        assertEquals("已取消", s.message)
    }

    @Test
    fun `消息与错误一次性消费`() = runTest {
        val repo = FakeDataBackupRepository().apply { estimateError = RuntimeException("e1") }
        val vm = DataManageViewModel(repo)
        vm.cancelOperation()
        assertEquals("已取消", vm.uiState.value.message)
        assertEquals("e1", vm.uiState.value.error)
        vm.consumeMessage()
        assertNull(vm.uiState.value.message, "消费即清防重放")
        vm.consumeError()
        assertNull(vm.uiState.value.error)
    }
}
