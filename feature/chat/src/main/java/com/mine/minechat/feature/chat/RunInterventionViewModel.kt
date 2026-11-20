package com.mine.minechat.feature.chat

import androidx.lifecycle.viewModelScope
import androidx.lifecycle.ViewModel
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.domain.repository.*
import com.mine.minechat.core.domain.session.*
import com.mine.minechat.core.domain.tool.*
import com.mine.minechat.core.model.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class InterventionChoices(
    val presets: List<OptionPickerItem> = emptyList(),
    val models: List<ModelInfo> = emptyList(),
    val tools: List<OptionPickerItem> = emptyList(),
    val namesByGroup: Map<String, Set<String>> = emptyMap(),
)

class RunInterventionViewModel(
    private val owner: SessionConfigOwner, private val access: SessionConfigAccess, private val sessions: SessionRepository,
    presets: PresetRepository, models: ModelRepository, catalog: ToolCatalog, servers: McpServerRepository,
    private val logs: SessionLogSource,
) : ViewModel() {
    val config = access.observe(owner)
    val local = owner.sessionId?.let(sessions::observesLocalInterventions) ?: flowOf(false)
    private companion object { val writes = Mutex() }
    private val failure = MutableStateFlow<String?>(null)
    val error = failure.asStateFlow()

    // Finish an accepted write even when its navigation entry is popped immediately.
    fun write(block: suspend () -> Unit) {
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                try {
                    writes.withLock { block() }
                    failure.value = null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure.value = e.message ?: "保存失败"
                }
            }
        }
    }
    private val options = servers.servers.map { list -> catalog.poolTools(list.filter { it.enabled }.map { it.id })
        .filter { modelVisibleTool(it.definition, TurnIdentity(owner.sessionId.orEmpty())) } }
    internal val choices = combine(presets.presets, models.models, options) { allPresets, allModels, tools ->
        InterventionChoices(allPresets.map { OptionPickerItem(it.id, it.name) },
            allModels.chatSelectable(),
            tools.map { OptionPickerItem(it.definition.name, toolLabel(it.definition)) }.sortedBy { it.label },
            tools.groupBy { it.definition.group }.mapValues { (_, members) -> members.map { it.definition.name }.toSet() })
    }

    suspend fun change(phase: RunPhase, edit: (RunIntervention) -> RunIntervention) {
        fun update(current: SessionConfig): SessionConfig {
            val stages = current.runInterventions
            val changed = edit(stages.find { it.phase == phase } ?: RunIntervention(phase))
            val next = (stages.filterNot { it.phase == phase } + changed)
                .filter { it.hasLegacyActions || it.steps.isNotEmpty() }.sortedBy { it.phase.ordinal }
            next.validateInterventions()
            return current.copy(runInterventions = next)
        }
        access.update(owner, ::update)
    }

    fun updateStep(phase: RunPhase, id: String, edit: (InterventionStep, SessionConfig) -> InterventionStep) = write {
        access.update(owner) { current ->
            current.copy(runInterventions = current.runInterventions.map { stage ->
                if (stage.phase != phase) stage else stage.copy(steps = stage.steps.map { step ->
                    if (step.id == id) edit(step, current) else step
                })
            }.also { it.validateInterventions() })
        }
    }

    internal suspend fun lastExecution(stepId: String): StepExecutionSummary? = withContext(Dispatchers.IO) {
        val session = owner.sessionId ?: return@withContext null
        val events = logs.read(session).filter { it.type == "intervention/step" && it.payload["stepId"]?.jsonPrimitive?.content == stepId }
        val last = events.lastOrNull() ?: return@withContext null
        val sameRun = events.filter { it.payload["runId"] == last.payload["runId"] }
        val tools = sameRun.filter { it.payload["status"]?.jsonPrimitive?.content == "tool" }
            .mapNotNull { it.payload["detail"]?.jsonPrimitive?.content }.distinct()
        StepExecutionSummary(last.ts, last.payload["status"]?.jsonPrimitive?.content.orEmpty(),
            last.payload["detail"]?.jsonPrimitive?.content.orEmpty(), tools, last.payload["modelId"]?.jsonPrimitive?.content.orEmpty(),
            last.payload["presetId"]?.jsonPrimitive?.content.orEmpty(), last.payload["historyMessages"]?.jsonPrimitive?.intOrNull ?: 0)
    }

    fun restore() = write { sessions.setLocalInterventions(requireNotNull(owner.sessionId), null) }

    private fun toolLabel(def: ToolDefinition): String = when (def.name) {
        "search_knowledge" -> "检索知识库"
        "generate_image" -> "生成图片"
        "generate_image_advanced" -> "高级生图"
        "get_image_task" -> "查询图片任务"
        else -> def.description.lineSequence().firstOrNull()?.substringBefore('。')?.take(45)
            ?.takeIf { it.isNotBlank() }?.let { "$it · ${def.name}" } ?: def.name
    }
}

internal data class StepExecutionSummary(val time: Long, val status: String, val detail: String, val tools: List<String>,
    val modelId: String, val presetId: String, val historyMessages: Int)
