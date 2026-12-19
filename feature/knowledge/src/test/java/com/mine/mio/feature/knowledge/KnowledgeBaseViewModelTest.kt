package com.mine.mio.feature.knowledge

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.KnowledgeDocument
import com.mine.mio.core.model.KnowledgeDocumentStatus
import com.mine.mio.core.model.KnowledgeSearchResult
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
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
import java.io.IOException
import java.util.UUID

// KnowledgeBaseViewModel 契约单测（纯 JVM，仓库全 fake）：空库守卫、摘要计数、创建/删除弹窗状态机。
// 脚手架：Main 落 UnconfinedTestDispatcher；uiState 是 WhileSubscribed stateIn，断言前须订阅打开上游。
@OptIn(ExperimentalCoroutinesApi::class)
class KnowledgeBaseViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeKnowledgeBaseRepository : KnowledgeBaseRepository {
        override val knowledgeBases = MutableStateFlow<List<KnowledgeBase>>(emptyList())
        val upserts = mutableListOf<KnowledgeBase>()
        val deletes = mutableListOf<String>()
        var upsertError: Throwable? = null
        var deleteError: Throwable? = null
        override suspend fun getById(id: String): KnowledgeBase? = TODO()
        override suspend fun upsert(knowledgeBase: KnowledgeBase) {
            upsertError?.let { throw it }
            upserts += knowledgeBase
            // 模拟真仓库落库自动回流：列表流同步刷新（按 id 去重换位）
            knowledgeBases.value = knowledgeBases.value.filterNot { it.id == knowledgeBase.id } + knowledgeBase
        }
        override suspend fun delete(id: String) {
            deleteError?.let { throw it }
            deletes += id
            knowledgeBases.value = knowledgeBases.value.filterNot { it.id == id }
        }
    }

    private class FakeKnowledgeIndexRepository : KnowledgeIndexRepository {
        private val docsFlows = mutableMapOf<String, MutableStateFlow<List<KnowledgeDocument>>>()
        fun docsFlow(kbId: String) = docsFlows.getOrPut(kbId) { MutableStateFlow(emptyList<KnowledgeDocument>()) }
        override fun documents(kbId: String): Flow<List<KnowledgeDocument>> = docsFlow(kbId)
        override suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray) { TODO() }
        override suspend fun retryDocument(docId: String) { TODO() }
        override suspend fun readDocumentSource(docId: String) = null
        override suspend fun renameDocument(docId: String, name: String) = Unit

        override suspend fun deleteDocument(docId: String) { TODO() }
        override suspend fun search(kbId: String, query: String): KnowledgeSearchResult = TODO()
        override suspend fun rebuild(kbId: String) { TODO() }
        override suspend fun staleCount(kbId: String): Int = TODO()
    }

    private fun kb(id: String) = KnowledgeBase(id = id, name = "库$id")

    private fun doc(id: String, kbId: String = "kb1", status: KnowledgeDocumentStatus) =
        KnowledgeDocument(id = id, kbId = kbId, name = id, status = status)

    // 打开 WhileSubscribed 订阅（无订阅者时 uiState.value 停在初值）
    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: KnowledgeBaseViewModel) =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.toList(mutableListOf()) }

    @Test
    fun `空库列表走守卫不崩且往复切换`() = runTest {
        val kbRepo = FakeKnowledgeBaseRepository()
        val vm = KnowledgeBaseViewModel(kbRepo, FakeKnowledgeIndexRepository())
        subscribe(vm)
        assertTrue(vm.uiState.value.summaries.isEmpty(), "空列表直接 flowOf 空摘要，避开 combine 空参崩溃")
        kbRepo.knowledgeBases.value = listOf(kb("kb1"))
        assertEquals(1, vm.uiState.value.summaries.size, "出现库即出摘要")
        kbRepo.knowledgeBases.value = emptyList()
        assertTrue(vm.uiState.value.summaries.isEmpty(), "列表清空回到守卫分支")
    }

    @Test
    fun `文档状态折叠摘要计数`() = runTest {
        val kbRepo = FakeKnowledgeBaseRepository()
        val indexRepo = FakeKnowledgeIndexRepository()
        val vm = KnowledgeBaseViewModel(kbRepo, indexRepo)
        subscribe(vm)
        kbRepo.knowledgeBases.value = listOf(kb("kb1"))
        indexRepo.docsFlow("kb1").value = listOf(
            doc("d1", status = KnowledgeDocumentStatus.PENDING),
            doc("d2", status = KnowledgeDocumentStatus.INDEXING),
            doc("d3", status = KnowledgeDocumentStatus.FAILED),
            doc("d4", status = KnowledgeDocumentStatus.READY),
        )
        val summary = vm.uiState.value.summaries.single()
        assertEquals(4, summary.docCount)
        assertEquals(2, summary.indexingCount, "PENDING 与 INDEXING 都算未就绪")
        assertEquals(1, summary.failedCount)
        assertTrue(summary.hasIndexing)
        assertTrue(summary.hasFailed)
    }

    @Test
    fun `创建空白名拦截弹窗保持`() = runTest {
        val kbRepo = FakeKnowledgeBaseRepository()
        val vm = KnowledgeBaseViewModel(kbRepo, FakeKnowledgeIndexRepository())
        subscribe(vm)
        vm.onCreateClick()
        assertTrue(vm.uiState.value.showCreateDialog)
        vm.onCreateNameChange("   ")
        vm.onCreateConfirm()
        assertTrue(kbRepo.upserts.isEmpty(), "空白名不落库")
        assertTrue(vm.uiState.value.showCreateDialog, "拦截后弹窗保持打开")
        assertFalse(vm.uiState.value.canCreate)
    }

    @Test
    fun `创建合法名trim落库弹窗复位`() = runTest {
        val kbRepo = FakeKnowledgeBaseRepository()
        val vm = KnowledgeBaseViewModel(kbRepo, FakeKnowledgeIndexRepository())
        subscribe(vm)
        vm.onCreateClick()
        vm.onCreateNameChange(" 库A ")
        vm.onCreateConfirm()
        val saved = kbRepo.upserts.single()
        assertEquals("库A", saved.name, "名称 trim 落库")
        assertEquals(4, UUID.fromString(saved.id).version(), "id 为纯 UUID v4（档 B 统一）")
        assertTrue(saved.createdAt > 0, "创建时间戳非零")
        assertFalse(vm.uiState.value.showCreateDialog, "确认后弹窗关闭")
        assertEquals("", vm.uiState.value.createName, "表单复位")
    }

    @Test
    fun `删除确认删目标库并清弹窗`() = runTest {
        val kbRepo = FakeKnowledgeBaseRepository()
        val vm = KnowledgeBaseViewModel(kbRepo, FakeKnowledgeIndexRepository())
        subscribe(vm)
        val target = KnowledgeSummary(knowledgeBase = kb("kb1"), docCount = 3)
        vm.onDeleteRequest(target)
        assertEquals(target, vm.uiState.value.deleteTarget, "弹窗暂存待删摘要")
        vm.onDeleteConfirm()
        assertEquals(listOf("kb1"), kbRepo.deletes, "确认删除传库 id")
        assertNull(vm.uiState.value.deleteTarget, "确认后弹窗目标清空")
        vm.onDeleteConfirm() // 无暂存目标 → 不再删
        assertEquals(1, kbRepo.deletes.size)
    }

    @Test
    fun `单库文档流未发射时不阻塞列表首帧与新建弹窗`() = runTest {
        val kbRepo = FakeKnowledgeBaseRepository().apply {
            knowledgeBases.value = listOf(kb("kb1"))
        }
        val silentIndex = object : KnowledgeIndexRepository {
            override fun documents(kbId: String): Flow<List<KnowledgeDocument>> =
                kotlinx.coroutines.flow.flow { kotlinx.coroutines.awaitCancellation() }
            override suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray) = Unit
            override suspend fun retryDocument(docId: String) = Unit
            override suspend fun readDocumentSource(docId: String) = null
            override suspend fun renameDocument(docId: String, name: String) = Unit
            override suspend fun deleteDocument(docId: String) = Unit
            override suspend fun search(kbId: String, query: String): KnowledgeSearchResult = TODO()
            override suspend fun rebuild(kbId: String) = Unit
            override suspend fun staleCount(kbId: String): Int = 0
        }
        val vm = KnowledgeBaseViewModel(kbRepo, silentIndex)
        subscribe(vm)
        assertTrue(vm.uiState.value.loaded, "单库文档流卡住也不得拖死整页骨架")
        assertEquals(listOf("kb1"), vm.uiState.value.summaries.map { it.knowledgeBase.id })
        vm.onCreateClick()
        assertTrue(vm.uiState.value.showCreateDialog, "新建弹窗必须正常打开")
    }

    @Test
    fun `反例：单库文档流抛异常不崩整页其余知识库摘要仍正常展示`() = runTest {
        val warnings = mutableListOf<String>()
        MineLog.install { level, tag, msg, _ ->
            if (level == MineLog.Level.W) warnings += "$tag: $msg"
        }
        try {
            val kbRepo = FakeKnowledgeBaseRepository().apply {
                knowledgeBases.value = listOf(kb("kb-ok"), kb("kb-broken"))
            }
            val okDocs = MutableStateFlow(
                listOf(
                    doc("d1", kbId = "kb-ok", status = KnowledgeDocumentStatus.READY),
                    doc("d2", kbId = "kb-ok", status = KnowledgeDocumentStatus.FAILED),
                ),
            )
            val partialFailIndex = object : KnowledgeIndexRepository {
                override fun documents(kbId: String): Flow<List<KnowledgeDocument>> =
                    if (kbId == "kb-broken") flow { throw IOException("corrupted index") } else okDocs
                override suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray) = Unit
                override suspend fun retryDocument(docId: String) = Unit
                override suspend fun readDocumentSource(docId: String) = null
                override suspend fun renameDocument(docId: String, name: String) = Unit
                override suspend fun deleteDocument(docId: String) = Unit
                override suspend fun search(kbId: String, query: String): KnowledgeSearchResult = TODO()
                override suspend fun rebuild(kbId: String) = Unit
                override suspend fun staleCount(kbId: String): Int = 0
            }
            val vm = KnowledgeBaseViewModel(kbRepo, partialFailIndex)
            subscribe(vm)

            assertTrue(vm.uiState.value.loaded)
            val summaries = vm.uiState.value.summaries.associateBy { it.knowledgeBase.id }
            assertEquals(2, summaries.size, "单库异常不得拖垮整份列表")
            assertEquals(2, summaries.getValue("kb-ok").docCount)
            assertEquals(1, summaries.getValue("kb-ok").failedCount)
            assertEquals(0, summaries.getValue("kb-broken").docCount, "故障库回退 0 文档不崩")
            assertTrue(warnings.any { it.contains("kb-broken") })
        } finally {
            MineLog.reset()
        }
    }

    @Test
    fun `反例：创建与删除知识库远端失败收容不崩并弹Error提示`() = runTest {
        val kbRepo = FakeKnowledgeBaseRepository().apply {
            upsertError = IOException("create kb failed")
            deleteError = IOException("delete kb failed")
        }
        val vm = KnowledgeBaseViewModel(kbRepo, FakeKnowledgeIndexRepository())
        subscribe(vm)
        val notices = mutableListOf<AppSnackbarNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { notices += it } }

        vm.onCreateClick()
        vm.onCreateNameChange("测试库")
        vm.onCreateConfirm()
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertTrue(notices.last().message.contains("create kb failed"))

        vm.onDeleteRequest(KnowledgeSummary(kb("kb1"), docCount = 1))
        vm.onDeleteConfirm()
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertTrue(notices.last().message.contains("delete kb failed"))
    }
}
