package com.mine.mio.feature.chat.attachments

import com.mine.mio.core.domain.repository.NodeFileRepository
import com.mine.mio.core.editor.format.FileKind
import com.mine.mio.core.model.NodeFileStat
import com.mine.mio.core.model.NodeFileText
import java.io.File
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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatFileViewerViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `loads remote source file with syntax kind and truncated snackbar`() = runTest(dispatcher) {
        val repo = object : NodeFileRepository {
            override val scopeNodeId: String = "cloud-1"
            override suspend fun stat(path: String): NodeFileStat? = null
            override suspend fun readText(path: String, maxBytes: Int): NodeFileText = NodeFileText(
                path = path,
                name = "hello.py",
                text = "print('ok')\n",
                encoding = "UTF-8",
                totalBytes = 3_000_000L,
                truncated = true,
            )
            override suspend fun openLocalCopy(path: String): File? = null
        }
        val vm = ChatFileViewerViewModel(repo)
        vm.load("file:///var/lib/mio-server/files/hello.py", "hello.py", "读取失败", "已截断")
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.loading)
        assertNull(state.errorText)
        assertEquals("hello.py", state.title)
        assertEquals(FileKind.Python, state.kind)
        assertTrue(state.readOnly)
        assertEquals("已截断", state.readOnlyReason)
        assertEquals("已截断", state.snackbar?.message)
        assertNotNull(state.document)
        assertEquals("print('ok')\n", state.document?.text())
    }

    @Test
    fun `shows readable error when file is unreadable`() = runTest(dispatcher) {
        val repo = object : NodeFileRepository {
            override val scopeNodeId: String = "cloud-1"
            override suspend fun stat(path: String): NodeFileStat? = null
            override suspend fun readText(path: String, maxBytes: Int): NodeFileText? = null
            override suspend fun openLocalCopy(path: String): File? = null
        }
        val vm = ChatFileViewerViewModel(repo)
        vm.load("file:///missing.kt", "missing.kt", "文件不存在或无法读取", "已截断")
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.loading)
        assertNull(state.document)
        assertEquals("文件不存在或无法读取", state.errorText)
    }
}
