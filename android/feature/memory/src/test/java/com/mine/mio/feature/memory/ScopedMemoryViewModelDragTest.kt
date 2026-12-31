package com.mine.mio.feature.memory

import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// [ScopedMemoryViewModel] 拖拽契约单测（对齐 ProviderViewModel）：全列一条持久序；
// 换位同步累积在 dragOrder 自身上、不回读派生流（派生流滞后一帧会导致换错位再弹回 = 页面闪烁回跳的根因）；
// 拖拽中仓库回流被闸门挡住；结束一次性全量写回。常驻开关用例已随开关移入编辑页退役（2026-11-10）。
@OptIn(ExperimentalCoroutinesApi::class)
class ScopedMemoryViewModelDragTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun vm(repo: FakeMemoryRepository) = ScopedMemoryViewModel(repo)

    // 非常驻文件（pinned 默认 false）：证明排序不依赖常驻开关
    private fun mem(name: String, sortOrder: Int) =
        MemoryFile(category = MemoryCategory.PROFILE, name = name, content = "c", updatedAt = 0L, sortOrder = sortOrder)

    // 打开两条 WhileSubscribed 订阅（stateIn 无订阅者时 value 停在初值）
    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: ScopedMemoryViewModel) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.shownByCategory.toList(mutableListOf()) }
    }

    @Test
    fun `非常驻项连续换位同步累积并全量写回`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = vm(repo)
        subscribe(vm)
        vm.bind(MemoryScope.global())
        repo.emitFiles(MemoryScope.global(), listOf(mem("p1", 0), mem("p2", 1), mem("p3", 2)))
        // 两次换位背靠背（不等重组）：p1→尾，再把尾上的 p1→头；净效果 = 原序
        vm.onMove(0, 2)
        assertEquals(listOf("p2", "p3", "p1"), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name }, "第一换位即时生效")
        vm.onMove(2, 0)
        assertEquals(listOf("p1", "p2", "p3"), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name }, "第二换位累积在第一换位结果上")
        vm.onDragFinished()
        assertEquals(listOf("p1", "p2", "p3"), repo.reorderCalls.single().third, "结束按最终序全量写回（非常驻项也在内）")
    }

    @Test
    fun `松手拆覆盖层不回跳镜像即终态`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = vm(repo)
        subscribe(vm)
        vm.bind(MemoryScope.global())
        repo.emitFiles(MemoryScope.global(), listOf(mem("p1", 0), mem("p2", 1), mem("p3", 2)))
        vm.onMove(0, 2)
        assertEquals(listOf("p2", "p3", "p1"), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name })
        // 松手：fake 仓库不回流（模拟 Room 写库+重发的异步窗口）——拆覆盖层后展示必须仍是终序，
        // 否则就是「弹回旧位 → 回流到场再跳一次」的两段式回跳
        vm.onDragFinished()
        assertEquals(
            listOf("p2", "p3", "p1"),
            vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name },
            "拆覆盖层前底序镜像已同步为终态：松手零回跳（对齐 ProviderViewModel）",
        )
        assertEquals(listOf("p2", "p3", "p1"), repo.reorderCalls.single().third, "库写仍按终序全量落")
    }

    @Test
    fun `拖拽中仓库回流被闸门挡住`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = vm(repo)
        subscribe(vm)
        vm.bind(MemoryScope.global())
        val p1 = mem("p1", 0)
        val p2 = mem("p2", 1)
        repo.emitFiles(MemoryScope.global(), listOf(p1, p2))
        vm.onMove(0, 1)
        assertEquals(listOf("p2", "p1"), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name })
        // 拖拽中后台沉淀写入触发回流（新实例）：不得覆盖拖拽中的顺序
        repo.emitFiles(MemoryScope.global(), listOf(p1.copy(updatedAt = 1L), p2.copy(updatedAt = 1L)))
        assertEquals(listOf("p2", "p1"), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name }, "拖拽中回流被忽略")
        vm.onDragFinished()
        assertEquals(listOf("p2", "p1"), repo.reorderCalls.single().third)
        // 闸门重开：后续回流恢复进 UI（fake 不回写 sortOrder，展示仍按库内 sortOrder）
        repo.emitFiles(MemoryScope.global(), listOf(mem("p1", 0), mem("p2", 1), mem("p3", 2)))
        assertEquals(
            listOf("p1", "p2", "p3"),
            vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name },
            "拖拽结束后回流照常进 UI",
        )
    }

    @Test
    fun `无换位松手零写库`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = vm(repo)
        subscribe(vm)
        vm.bind(MemoryScope.global())
        repo.emitFiles(MemoryScope.global(), listOf(mem("p1", 0)))
        // 长按未换位即松手：onDragFinished 不写库、不误吞后续回流
        vm.onDragFinished()
        assertTrue(repo.reorderCalls.isEmpty(), "无拖动零写")
        repo.emitFiles(MemoryScope.global(), listOf(mem("p1", 0).copy(updatedAt = 1L)))
        assertEquals(listOf(1L), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.updatedAt }, "未拖拽时回流照常进 UI")
    }

    @Test
    fun `松手写库未完成及旧序回流不闪回终序到场后恢复`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repo = FakeMemoryRepository().apply { reorderGate = gate }
        val vm = vm(repo)
        subscribe(vm)
        vm.bind(MemoryScope.global())
        repo.emitFiles(MemoryScope.global(), listOf(mem("p1", 0), mem("p2", 1)))
        vm.onMove(0, 1) // [p2, p1]
        vm.onDragFinished()
        // 写库未提交时旧序回流不得闪回
        repo.emitFiles(MemoryScope.global(), listOf(mem("p1", 0).copy(updatedAt = 1L), mem("p2", 0)))
        assertEquals(listOf("p2", "p1"), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name })
        // 提交后迟到的旧序回流仍屏蔽
        gate.complete(Unit)
        assertEquals(listOf("p2", "p1"), repo.reorderCalls.single().third)
        repo.emitFiles(MemoryScope.global(), listOf(mem("p1", 0).copy(updatedAt = 2L), mem("p2", 1)))
        assertEquals(listOf("p2", "p1"), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name })
        // 终序回流到场后解锁
        repo.emitFiles(MemoryScope.global(), listOf(mem("p2", 0).copy(updatedAt = 3L), mem("p1", 1)))
        assertEquals(listOf("p2", "p1"), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name })
        assertEquals(3L, vm.shownByCategory.value[MemoryCategory.PROFILE]?.first()?.updatedAt)
    }

    @Test
    fun `拖拽保存远端失败不崩溃且回滚顺序并提示错误`() = runTest {
        val repo = FakeMemoryRepository().apply {
            reorderError = IllegalStateException("HTTP 500")
        }
        val vm = vm(repo)
        subscribe(vm)
        vm.bind(MemoryScope.global())
        repo.emitFiles(MemoryScope.global(), listOf(mem("p1", 0), mem("p2", 1)))

        vm.onMove(0, 1)
        assertEquals(listOf("p2", "p1"), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name })

        vm.onDragFinished()

        assertEquals(
            listOf("p1", "p2"),
            vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name },
            "远端排序失败后必须回滚到原顺序且不得崩溃",
        )
        val notice = vm.message.value
        assertNotNull(notice, "失败后必须弹出错误提示")
        assertEquals(AppSnackbarType.Error, notice?.type)
        assertTrue(notice!!.message.contains("HTTP 500"))

        // 失败后闸门必须复位，后续仓库更新照常进入 UI
        repo.emitFiles(MemoryScope.global(), listOf(mem("p1", 0), mem("p2", 1), mem("p3", 2)))
        assertEquals(listOf("p1", "p2", "p3"), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name })
    }
}
