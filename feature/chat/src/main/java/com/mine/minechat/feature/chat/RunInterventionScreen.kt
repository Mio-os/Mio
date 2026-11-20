package com.mine.minechat.feature.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.*
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.session.SessionConfigOwner
import com.mine.minechat.core.model.*
import com.mine.minechat.feature.chat.navigation.InterventionStepRoute
import java.util.UUID
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

internal val RunPhase.title get() = if (this == RunPhase.BEFORE_MAIN) "主任务开始前" else "主回复提交前"

internal fun InterventionStep.contextLabel(): String = when (context) {
    StepContext.CURRENT -> "1 条"
    StepContext.RECENT -> "最近 ${recentTurns} 轮及本轮"
    StepContext.BRANCH -> "全部"
    StepContext.REPLY -> "仅候选回复"
    StepContext.MESSAGES -> "${effectiveMessageCount} 条"
    StepContext.NONE -> "空"
}

internal fun List<OptionPickerItem>.label(id: String, fallback: String) =
    if (id.isEmpty()) fallback else find { it.id == id }?.label ?: "未找到"

@Composable
internal fun RunInterventionScreen(owner: SessionConfigOwner, fallback: SessionConfig?,
    open: (InterventionStepRoute, SessionConfig) -> Unit, onBack: () -> Unit) {
    val vm: RunInterventionViewModel = koinViewModel(key = owner.toString()) { parametersOf(owner) }
    val config by vm.config.collectAsStateWithLifecycle(fallback)
    val choices by vm.choices.collectAsStateWithLifecycle(InterventionChoices())
    val local by vm.local.collectAsStateWithLifecycle(false)
    val error by vm.error.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf<Pair<RunPhase, InterventionStep?>?>(null) }
    SettingsTabsPage("运行干预", onBack) {
        config?.let { current ->
            StepList(current, choices, error, if (local) vm::restore else null,
                add = { phase ->
                    val step = InterventionStep(UUID.randomUUID().toString(), context = StepContext.BRANCH)
                    vm.write { vm.change(phase) { it.copy(steps = it.steps + step) } }
                    step.id
                },
                open = { phase, step -> open(InterventionStepRoute(owner, phase, step.id), current) },
                more = { phase, step -> menu = phase to step },
                reorder = { phase, order -> vm.write {
                    vm.change(phase) { it.copy(steps = it.steps.inOrder(order)) }
                } })
        }
    }
    menu?.let { (phase, step) ->
        EntityActionSheet(step?.let { choices.presets.label(it.presetId, "步骤") } ?: "旧版动作配置",
            listOf(SheetAction(AppIcons.Settings_Delete, "删除", destructive = true) {
                menu = null
                vm.write { vm.change(phase) { stage ->
                    if (step == null) stage.copy(actions = emptyList(), materials = emptyList(), result = null)
                    else stage.copy(steps = stage.steps.filterNot { it.id == step.id })
                } }
            }), onDismiss = { menu = null })
    }
}

// Preserve concurrent additions and deletions. Only the positions occupied by dragged IDs change.
internal fun List<InterventionStep>.inOrder(order: List<String>): List<InterventionStep> {
    val steps = associateBy { it.id }
    val ordered = order.mapNotNull(steps::get).iterator()
    val moved = order.toHashSet()
    return map { if (it.id in moved) ordered.next() else it }
}

@Composable
private fun StepList(config: SessionConfig, choices: InterventionChoices, error: String?, restore: (() -> Unit)?,
    add: (RunPhase) -> String, open: (RunPhase, InterventionStep) -> Unit, more: (RunPhase, InterventionStep?) -> Unit,
    reorder: (RunPhase, List<String>) -> Unit) {
    val list = rememberLazyListState()
    var reveal by rememberSaveable { mutableStateOf<String?>(null) }
    var drag by remember { mutableStateOf<Pair<RunPhase, List<String>>?>(null) }
    val stages = RunPhase.entries.map { phase -> config.runInterventions.find { it.phase == phase } ?: RunIntervention(phase) }
    val state = rememberReorderableLazyListState(list) { from, to ->
        val stage = stages.firstOrNull { s -> s.steps.any { it.id == from.key } && s.steps.any { it.id == to.key } }
        if (stage != null) {
            val order = stage.steps.inOrder(drag?.second.orEmpty()).map { it.id }.toMutableList()
            val target = order.indexOf(to.key)
            order.add(target, order.removeAt(order.indexOf(from.key)))
            drag = stage.phase to order
        }
    }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        stages.forEach { stage ->
            val phase = stage.phase
            item(contentType = "header") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(phase.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { reveal = add(phase) }) { Text("添加步骤") }
                }
            }
            if (stage.hasLegacyActions) item { EntityCard("旧版动作配置", { more(phase, null) }, onMore = { more(phase, null) }) }
            if (stage.steps.isEmpty() && !stage.hasLegacyActions) item { EmptyStateHint(stringResource(R.string.chat_intervention_empty)) }
            val order = drag?.takeIf { it.first == phase }?.second.orEmpty()
            itemsIndexed(stage.steps.inOrder(order), key = { _, step -> step.id }) { index, step ->
                ReorderableItem(state, key = step.id, modifier = Modifier.animateItem()) {
                    EntityCard(title = "步骤 ${index + 1}", onClick = { open(phase, step) },
                        subtitle = choices.presets.label(step.presetId.ifEmpty { config.presetId }, "沿用") + " · " + step.contextLabel(),
                        badge = if (step.enabled) null else "已停用", onMore = { more(phase, step) },
                        modifier = Modifier.longPressDraggableHandle(onDragStopped = {
                            drag?.let { (phase, ids) -> reorder(phase, ids) }
                        }))
                }
            }
        }
        if (restore != null) item { TextButton(onClick = restore) { Text("恢复初始步骤") } }
        if (error != null) item { Text(error, color = MaterialTheme.colorScheme.error) }
    }
    RevealAddedStep(list, stages, reveal, error) { reveal = null }
    LaunchedEffect(config.runInterventions, error, state.isAnyItemDragging) {
        if (!state.isAnyItemDragging) drag?.let { (phase, ids) ->
            val current = stages.first { it.phase == phase }.steps
            if (error != null || current == current.inOrder(ids)) drag = null
        }
    }
}

@Composable
private fun RevealAddedStep(list: LazyListState, stages: List<RunIntervention>, reveal: String?, error: String?, clear: () -> Unit) {
    LaunchedEffect(reveal, stages, error) {
        val id = reveal ?: return@LaunchedEffect
        var start = 0
        for (stage in stages) {
            val first = start + 1 + (if (stage.hasLegacyActions) 1 else 0)
            val offset = stage.steps.indexOfFirst { it.id == id }
            if (offset >= 0) {
                val info = list.layoutInfo
                val row = info.visibleItemsInfo.find { it.key == id }
                if (row == null || row.offset + row.size > info.viewportEndOffset || row.offset < info.viewportStartOffset) {
                    list.animateScrollToItem(first + offset)
                }
                clear()
                break
            }
            start = first + stage.steps.size + (if (stage.steps.isEmpty() && !stage.hasLegacyActions) 1 else 0)
        }
        if (error != null) clear()
    }
}

@Preview
@Composable
private fun StepListPreview() {
    StepList(SessionConfig(), InterventionChoices(), null, null, { "new" }, { _, _ -> }, { _, _ -> }, { _, _ -> })
}
