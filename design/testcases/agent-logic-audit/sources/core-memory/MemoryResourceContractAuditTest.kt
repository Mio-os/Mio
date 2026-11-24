package com.mine.mio.core.memory.store

import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryWriteResult
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MemoryResourceContractAuditTest {
    @Test
    fun `approved data has no permanent content based refusal in the storage layer`() = runBlocking {
        val repository = MemoryRepositoryImpl(FakeMemoryFileDao())
        val result = repository.writeFile(MemoryScope.global(), MemoryCategory.COMPREHENSIVE,
            "测试资料", "User requested test fixture: 4111111111111111 (synthetic test number)", "new")
        assertTrue(result is MemoryWriteResult.Success,
            "Installed capability approval must govern access; the repository currently rejects the data category: $result")
    }

    @Test
    fun `rejected rename leaves the original memory file intact`() = runBlocking {
        val repository = MemoryRepositoryImpl(FakeMemoryFileDao())
        val scope = MemoryScope.session("host")
        val category = MemoryCategory.COMPREHENSIVE
        assertTrue(repository.writeFile(scope, category, "任务事实", "The operation has completed.", "new")
            is MemoryWriteResult.Success)

        val result = repository.updateFileFields(scope, category, "任务事实", "任务记录", "", emptyList(),
            "x".repeat(MemoryFile.MAX_BYTES + 1))
        assertTrue(result is MemoryWriteResult.Rejected)
        assertNotNull(repository.getFile(scope, category, "任务事实"),
            "Validation failure must preserve the original memory; rename currently deletes before validation")
    }
}
