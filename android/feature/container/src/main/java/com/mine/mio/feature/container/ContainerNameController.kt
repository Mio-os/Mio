package com.mine.mio.feature.container

import com.mine.mio.core.domain.repository.ContainerRepository
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// 名称防抖落库：getById 为事实基，空白回退原名；Mutex 串行化防止 schedule/saveNow 并发竞态。
internal class ContainerNameController(
    private val envId: () -> String,
    private val name: () -> String,
    private val repo: ContainerRepository,
    private val scope: CoroutineScope,
    private val debounceMs: Long = 300L,
    private val isNodeActive: () -> Boolean = { true },
) {

    private val saveMutex = Mutex()
    private var saveJob: Job? = null

    fun schedule() {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(debounceMs)
            persist()
        }
    }

    fun saveNow() {
        saveJob?.cancel()
        saveJob = null
        scope.launch { persist() }
    }

    private suspend fun persist() {
        saveMutex.withLock {
            if (!isNodeActive()) return
            val id = envId()
            if (id.isEmpty()) return
            try {
                val env = repo.getById(id) ?: return
                if (!isNodeActive()) return
                val newName = name().trim().ifBlank { env.name }
                if (newName != env.name) repo.rename(env.id, newName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "保存工作环境名称失败: envId=$id", e)
            }
        }
    }

    private companion object {
        const val TAG = "ContainerNameController"
    }
}
