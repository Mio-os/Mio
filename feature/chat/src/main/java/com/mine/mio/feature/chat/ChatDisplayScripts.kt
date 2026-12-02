package com.mine.mio.feature.chat

import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.prompt.pipeline.PromptRouteResolver
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.PresetRepository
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

// 显示端正则脚本流：任一绑定脚本（助手私有 / 预设内置 / 引用全局）编辑、增删、启停 → 流重发射 → 渲染端即时换肤。
// 三级收集与 prompt 侧同口径（注入模式唯一权威）：预设内置只在 PRESET 收集；助手私有与引用全局不受模式影响。
// 产物只喂显示通道（DisplayRegexTransformer），prompt 管线不消费。
@Composable
internal fun ChatDisplayScripts.currentFor(viewModel: ChatViewModel, session: String?): List<RegexScript>? {
    val retained = viewModel.scriptSnapshot ?: return scripts.collectAsStateWithLifecycle(initialValue = null).value
    val live = retained.collectAsStateWithLifecycle().value
    return if (live != null && live.session == session) live.scripts else cachedFor(session)
}

internal data class DisplayScriptSnapshot(val session: String?, val scripts: List<RegexScript>)

@OptIn(ExperimentalCoroutinesApi::class)
class ChatDisplayScripts(
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val presetRepo: PresetRepository,
    private val regexRepo: RegexRepository,
    private val sessionRepo: SessionRepository,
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

    private fun scriptsFor(configFlow: Flow<SessionConfig?>): Flow<List<RegexScript>> =
        combine(currentAssistant(), configFlow, presetRepo.presets) { assistant, config, headers ->
            // 未选中助手（理论不可达）⇒ 空包兜底：三级全空产出零脚本
            val cfg = assistant?.let { PromptRouteResolver.effectiveConfig(config, it) } ?: SessionConfig()
            Triple(assistant, cfg, headers)
        }
            .distinctUntilChanged()
            .flatMapLatest { (assistant, cfg, headers) ->
                if (assistant == null || !cfg.regexEnabled) flowOf(emptyList())
                else {
                    val preset = cfg.presetId.takeIf { it.isNotBlank() }?.let { id ->
                        headers.firstOrNull { it.id == id }
                    }
                    combine(
                        regexRepo.observeByGroups(cfg.regexGroupIds, assistant.id),
                        preset?.let { regexRepo.observeByPreset(it.id) } ?: flowOf(emptyList()),
                    ) { grouped, owned -> grouped + owned }
                }
            }

    // 当前助手实体流（助手表任何变化实时重发射；未选中 → null）。
    private fun currentAssistant(): Flow<Assistant?> =
        combine(selection.currentAssistantId, assistantRepo.assistants) { id, list ->
            list.firstOrNull { it.id == id }
        }.distinctUntilChanged()

}
