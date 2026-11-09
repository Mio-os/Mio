package com.mine.minechat.feature.memory

import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// [ScopedMemoryViewModel] 拖拽契约单测（对齐 ProviderViewModel）：换位同步累积在 dragOrder 自身上、
// 不回读派生流（派生流滞后一帧会导致换错位再弹回 = 页面闪烁回跳的根因）；拖拽中仓库回流被闸门挡住；
// 结束才一次性写回常驻项。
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

    private fun vm(repo: FakeMemoryRepository) = ScopedMemoryViewModel(repo, FakeSessionRepo(), FakeScheduler())

    private fun pinned(name: String, sortOrder: Int) =
        MemoryFile(category = MemoryCategory.PROFILE, name = name, content = "c", updatedAt = 0L, pinned = true, sortOrder = sortOrder)

    // 打开两条 WhileSubscribed 订阅（stateIn 无订阅者时 value 停在初值）
    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: ScopedMemoryViewModel) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.shownByCategory.toList(mutableListOf()) }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.shownFiles.toList(mutableListOf()) }
    }

    @Test
    fun `连续换位同步累积不回读派生流`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = vm(repo)
        subscribe(vm)
        vm.bind(MemoryScope.global())
        repo.emitFiles(MemoryScope.global(), listOf(pinned("p1", 0), pinned("p2", 1), pinned("p3", 2)))
        // 两次换位背靠背（不等重组）：p1→尾，再把尾上的 p1→头；净效果 = 原序
        vm.onMove(0, 2)
        assertEquals(listOf("p2", "p3", "p1"), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name }, "第一换位即时生效")
        vm.onMove(2, 0)
        assertEquals(listOf("p1", "p2", "p3"), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name }, "第二换位累积在第一换位结果上")
        vm.onDragFinished()
        assertEquals(listOf("p1", "p2", "p3"), repo.reorderCalls.single().third, "结束按最终序一次性写回")
    }

    @Test
    fun `拖拽中仓库回流被闸门挡住`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = vm(repo)
        subscribe(vm)
        vm.bind(MemoryScope.global())
        val p1 = pinned("p1", 0)
        val p2 = pinned("p2", 1)
        repo.emitFiles(MemoryScope.global(), listOf(p1, p2))
        vm.onMove(0, 1)
        assertEquals(listOf("p2", "p1"), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name })
        // 拖拽中后台沉淀写入触发回流（新实例）：不得覆盖拖拽中的顺序
        repo.emitFiles(MemoryScope.global(), listOf(p1.copy(updatedAt = 1L), p2.copy(updatedAt = 1L)))
        assertEquals(listOf("p2", "p1"), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.name }, "拖拽中回流被忽略")
        vm.onDragFinished()
        assertEquals(listOf("p2", "p1"), repo.reorderCalls.single().third)
        // 闸门重开：后续回流恢复进 UI（fake 不回写 sortOrder，展示回落存储序 + 新文件可见）
        repo.emitFiles(
            MemoryScope.global(),
            listOf(p1, p2, MemoryFile(category = MemoryCategory.PROFILE, name = "p3", content = "c", updatedAt = 2L)),
        )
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
        repo.emitFiles(MemoryScope.global(), listOf(pinned("p1", 0)))
        // 长按未换位即松手：onDragFinished 不写库、不误吞后续回流
        vm.onDragFinished()
        assertTrue(repo.reorderCalls.isEmpty(), "无拖动零写")
        repo.emitFiles(MemoryScope.global(), listOf(pinned("p1", 0).copy(updatedAt = 1L)))
        assertEquals(listOf(1L), vm.shownByCategory.value[MemoryCategory.PROFILE]?.map { it.updatedAt }, "未拖拽时回流照常进 UI")
    }
}
