package com.mine.mio.feature.chat

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.prompt.pipeline.PromptRouteResolver
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.SessionConfig
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

// 显示端正则脚本流：任一绑定脚本（当前挂载助手私有 / 全局或会话引用）编辑、增删、启停 → 流重发射 → 渲染端即时换肤。
// 产物只喂显示通道（DisplayRegexTransformer），prompt 管线不消费。
internal data class DisplayScriptSnapshot(val session: String?, val scripts: List<RegexScript>)

@OptIn(ExperimentalCoroutinesApi::class)
class ChatDisplayScripts(
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val regexRepo: RegexRepository,
    private val sessionRepo: SessionRepository,
    private val configRepo: ConfigRepository? = null,
) {
    private val cacheLock = Any()
    private val cachedBySession = LruMap<String, List<RegexScript>>(16)

    internal fun cachedFor(session: String?): List<RegexScript>? = synchronized(cacheLock) {
        cachedBySession[session.orEmpty()]
    }

    internal suspend fun warm(session: String): List<RegexScript> {
        val config = if (session.isBlank()) flowOf(null) else sessionRepo.observeById(session).map { it?.config }
        return scriptsFor(config).first().also { putCached(session, it) }
    }

    private fun putCached(session: String?, list: List<RegexScript>) {
        synchronized(cacheLock) { cachedBySession[session.orEmpty()] = list }
    }

    // 当前会话的配置快照（null = 新聊天未落库态 ⇒ effectiveConfig 回退助手当前值一次）；切节点时清空旧节点缓存。
    internal val snapshots = combine(selection.backendGeneration, selection.selectedSessionId) { gen, sid -> gen to sid }
        .distinctUntilChanged()
        .flatMapLatest { (gen, sid) ->
            clearCacheIfGenerationChanged(gen)
            val config = if (sid.isNullOrBlank()) flowOf(null) else sessionRepo.observeById(sid).map { it?.config }
            scriptsFor(config).map { DisplayScriptSnapshot(sid, it) }.onEach { putCached(it.session, it.scripts) }
        }
    val scripts: Flow<List<RegexScript>> = snapshots.map { it.scripts }

    private var cachedGeneration = 0L

    private fun clearCacheIfGenerationChanged(gen: Long) {
        synchronized(cacheLock) {
            if (gen != cachedGeneration) {
                cachedGeneration = gen
                cachedBySession.clear()
            }
        }
    }

    private fun scriptsFor(configFlow: Flow<SessionConfig?>): Flow<List<RegexScript>> {
        val globalFlow = configRepo?.observeGlobal() ?: flowOf(SessionConfig())
        return combine(currentAssistant(), configFlow, globalFlow) { assistant, config, global ->
            val cfg = PromptRouteResolver.effectiveConfig(config, global)
            assistant to cfg
        }
            .distinctUntilChanged()
            .flatMapLatest { (assistant, cfg) ->
                if (!cfg.regexEnabled) flowOf(emptyList())
                else {
                    val sharedFlow = if (cfg.regexGroupIds.isEmpty()) flowOf(emptyList())
                    else regexRepo.observeByGroups(cfg.regexGroupIds, assistant?.id).onStart { emit(emptyList()) }
                    val privateFlow = if (assistant == null) flowOf(emptyList())
                    else regexRepo.observeByOwner(assistant.id).onStart { emit(emptyList()) }
                    combine(sharedFlow, privateFlow) { shared, priv ->
                        (shared + priv).distinctBy { it.id }
                    }
                }
            }
    }

    // 当前助手实体流（助手表任何变化实时重发射；未选中 → null）。
    private fun currentAssistant(): Flow<Assistant?> =
        combine(selection.currentAssistantId, assistantRepo.assistants.onStart { emit(emptyList()) }) { id, list ->
            list.firstOrNull { it.id == id }
        }.distinctUntilChanged()

}
