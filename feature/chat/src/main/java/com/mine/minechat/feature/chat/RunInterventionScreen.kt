package com.mine.minechat.feature.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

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
    val error by vm.error.collectAsStateWithLifecycle()
    var menu by remember(owner) { mutableStateOf<Pair<RunPhase, InterventionStep?>?>(null) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var creating by remember(owner) { mutableStateOf(false) }
    val steps = remember(config?.runInterventions) { config?.runInterventions.orEmpty().listedSteps() }

    SettingsTabsPage("运行干预", onBack, topBarActions = {
        IconButton(enabled = config != null && !creating, onClick = {
            creating = true
            scope.launch {
                try {
                    val id = UUID.randomUUID().toString()
                    val saved = vm.addStep(id) ?: return@launch
                    ensureActive()
                    list.requestScrollToItem(saved.runInterventions.listedSteps().lastIndex)
                    open(InterventionStepRoute(owner, id), saved)
                } finally {
                    creating = false
                }
            }
        }) { Icon(AppIcons.Add, contentDescription = "添加步骤") }
    }) {
        config?.let { current ->
            StepList(list, current, steps, choices, error,
                open = { id -> open(InterventionStepRoute(owner, id), current) },
                more = { phase, step -> menu = phase to step }, reorder = vm::reorderSteps)
        }
    }
    menu?.let { (phase, step) ->
        EntityActionSheet(step?.let { choices.presets.label(it.presetId, "步骤") } ?: "旧版动作配置",
            listOf(SheetAction(AppIcons.Settings_Delete, "删除", destructive = true) {
                menu = null
                if (step == null) vm.clearLegacy(phase) else vm.deleteStep(step.id)
            }), onDismiss = { menu = null })
    }
}

@Composable
private fun StepList(list: LazyListState, config: SessionConfig, steps: List<ListedStep>, choices: InterventionChoices, error: String?,
    open: (String) -> Unit, more: (RunPhase, InterventionStep?) -> Unit, reorder: (List<String>) -> Unit) {
    var dragOrder by remember { mutableStateOf<List<String>?>(null) }
    val displayed = remember(steps, dragOrder) { steps.inOrder(dragOrder.orEmpty()) }
    val state = rememberReorderableLazyListState(list) { from, to ->
        val ids = steps.inOrder(dragOrder.orEmpty()).map { it.id }.toMutableList()
        val source = ids.indexOf(from.key)
        val target = ids.indexOf(to.key)
        if (source >= 0 && target >= 0) {
            ids.add(target, ids.removeAt(source))
            dragOrder = ids
        }
    }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Dimens.pageSideInset, end = Dimens.pageSideInset,
            top = LocalSettingsTabsTopInset.current + Dimens.spacingL, bottom = Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        if (displayed.isEmpty() && config.runInterventions.none { it.hasLegacyActions }) {
            item { EmptyStateHint(stringResource(R.string.chat_intervention_empty)) }
        }
        itemsIndexed(displayed, key = { _, row -> row.id }) { index, row ->
            val step = row.step
            ReorderableItem(state, key = row.id, modifier = Modifier.animateItem()) {
                EntityCard(title = "步骤 ${index + 1}", onClick = { open(step.id) },
                    subtitle = choices.presets.label(step.presetId.ifEmpty { config.presetId }, "沿用") + " · " + step.contextLabel(),
                    badge = if (step.enabled) null else "已停用", onMore = { more(row.phase, step) },
                    modifier = Modifier.longPressDraggableHandle(onDragStopped = { dragOrder?.let(reorder) }))
            }
        }
        config.runInterventions.filter { it.hasLegacyActions }.forEach { stage ->
            item(key = stage.phase) {
                EntityCard("旧版动作配置", { more(stage.phase, null) }, onMore = { more(stage.phase, null) })
            }
        }
        if (error != null) item { Text(error, color = MaterialTheme.colorScheme.error) }
    }
    LaunchedEffect(steps, error, state.isAnyItemDragging, dragOrder) {
        if (!state.isAnyItemDragging && (error != null || steps == displayed)) dragOrder = null
    }
}

@Preview
@Composable
private fun StepListPreview() {
    StepList(rememberLazyListState(), SessionConfig(), emptyList(), InterventionChoices(), null, {}, { _, _ -> }, {})
}
