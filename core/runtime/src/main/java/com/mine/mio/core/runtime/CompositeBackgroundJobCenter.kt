package com.mine.mio.core.runtime

import com.mine.mio.core.domain.harness.HarnessDisposable
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.JobProvider
import com.mine.mio.core.domain.tool.MutableBackgroundJobCenter
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

// 可动态热插拔聚合器：汇总内置（Shell / MCP / Media）与运行期动态注册的 JobProvider 为单一 BackgroundJobCenter。
@OptIn(ExperimentalCoroutinesApi::class)
class CompositeBackgroundJobCenter(
    initialProviders: List<JobProvider> = emptyList(),
    scope: CoroutineScope,
) : MutableBackgroundJobCenter {

    private val providersFlow = MutableStateFlow(initialProviders.toList())

    override val jobs: StateFlow<List<BackgroundJobSnapshot>> = providersFlow
        .flatMapLatest { list ->
            if (list.isEmpty()) {
                flowOf(emptyList())
            } else {
                combine(list.map { it.jobs }) { lists ->
                    lists.asSequence()
                        .flatMap { it.asSequence() }
                        .sortedByDescending { it.startedAt }
                        .toList()
                }
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override fun registerProvider(provider: JobProvider): HarnessDisposable {
        providersFlow.update { current -> if (provider in current) current else current + provider }
        val disposed = AtomicBoolean(false)
        return HarnessDisposable {
            if (disposed.compareAndSet(false, true)) {
                providersFlow.update { current -> current.filterNot { it === provider } }
            }
        }
    }

    override suspend fun readOutput(id: String): String {
        val current = providersFlow.value
        val owner = findOwner(current, id)
        if (owner != null) return owner.readOutput(id)
        for (provider in current) {
            val out = provider.readOutput(id)
            if (out.isNotEmpty()) return out
        }
        return ""
    }

    override fun cancel(id: String) {
        val current = providersFlow.value
        val owner = findOwner(current, id)
        if (owner != null) {
            owner.cancel(id)
        } else {
            current.forEach { it.cancel(id) }
        }
    }

    private fun findOwner(current: List<JobProvider>, id: String): JobProvider? =
        current.firstOrNull { provider -> provider.jobs.value.any { it.id == id } }
}
