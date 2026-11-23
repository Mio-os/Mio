package com.mine.mio.core.runtime

import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.JobProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

// 薄聚合器：把全部 JobProvider（Shell / MCP / Media / 未来扩展）汇总为单一 BackgroundJobCenter。
class CompositeBackgroundJobCenter(
    private val providers: List<JobProvider>,
    scope: CoroutineScope,
) : BackgroundJobCenter {

    override val jobs: StateFlow<List<BackgroundJobSnapshot>> = if (providers.isEmpty()) {
        MutableStateFlow(emptyList())
    } else {
        combine(providers.map { it.jobs }) { lists ->
            lists.asSequence()
                .flatMap { it.asSequence() }
                .sortedByDescending { it.startedAt }
                .toList()
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    override suspend fun readOutput(id: String): String {
        val owner = findOwner(id)
        if (owner != null) return owner.readOutput(id)
        for (provider in providers) {
            val out = provider.readOutput(id)
            if (out.isNotEmpty()) return out
        }
        return ""
    }

    override fun cancel(id: String) {
        val owner = findOwner(id)
        if (owner != null) {
            owner.cancel(id)
        } else {
            providers.forEach { it.cancel(id) }
        }
    }

    private fun findOwner(id: String): JobProvider? =
        providers.firstOrNull { provider -> provider.jobs.value.any { it.id == id } }
}
