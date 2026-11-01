package com.mine.minechat.feature.workenv

import com.mine.minechat.core.domain.repository.WorkEnvRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 名称防抖落库（从 VM 拆出守 300 行硬门；口径照 KnowledgeDetailViewModel：getById 为事实基、空白回退原名）。 */
internal class WorkEnvNameController(
    private val envId: () -> String,
    private val name: () -> String,
    private val repo: WorkEnvRepository,
    private val scope: CoroutineScope,
    private val debounceMs: Long = 300L,
) {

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
        val id = envId()
        if (id.isEmpty()) return
        val env = repo.getById(id) ?: return
        val newName = name().trim().ifBlank { env.name }
        if (newName != env.name) repo.rename(env.id, newName)
    }
}
