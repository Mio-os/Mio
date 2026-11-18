package com.mine.minechat.feature.automation.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationPosition
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.hasTimeTrigger
import com.mine.minechat.feature.automation.R
import com.mine.minechat.feature.automation.executionLabel

private val PublicActions = listOf(AutomationAction.PROMPT, AutomationAction.MEMORY_CONSOLIDATE)
private val ExecutionTypes = listOf(ExecutionKind.CHILD, ExecutionKind.DELIVER, ExecutionKind.INJECT)
private val ReturnOptions = listOf(true, false)

internal data class ExecutionOptions(
    val usesTimeOnly: Boolean,
    val position: AutomationPosition?,
    val canChangePosition: Boolean,
    val returnResult: Boolean,
    val canChangeReturn: Boolean,
    val canReturn: Boolean,
)

internal fun executionOptions(task: AutomationTask, executionSelected: Boolean): ExecutionOptions {
    val delivery = executionSelected && task.execution == ExecutionKind.DELIVER
    val hasTime = task.hasTimeTrigger()
    val timeOnly = hasTime && task.triggers.none { it is AutomationTrigger.Rounds }
    val fixedReturn = task.execution == ExecutionKind.CHILD && hasTime &&
        (task.anchorType == "GLOBAL" || task.anchorType == "ASSISTANT")
    return ExecutionOptions(
        usesTimeOnly = timeOnly,
        position = when {
            timeOnly -> null
            delivery || !executionSelected -> AutomationPosition.AFTER_REPLY
            else -> task.position
        },
        canChangePosition = executionSelected && !delivery && !timeOnly,
        returnResult = executionSelected && !delivery && task.returnResult,
        canChangeReturn = executionSelected && !delivery,
        canReturn = !fixedReturn,
    )
}

@Composable
internal fun ExecutionSection(
    task: AutomationTask,
    executionSelected: Boolean,
    onAction: (AutomationAction) -> Unit,
    onPick: (ExecutionKind) -> Unit,
    onPosition: (AutomationPosition) -> Unit,
    onReturn: (Boolean) -> Unit,
) {
    val options = executionOptions(task, executionSelected)
    CardGroup(title = { Text(stringResource(R.string.automation_action_label)) }) {
        item(headlineContent = {
            SegmentedChoiceRow(
                options = PublicActions,
                selected = task.action,
                onSelect = onAction,
                label = {
                    stringResource(if (it == AutomationAction.MEMORY_CONSOLIDATE)
                        R.string.automation_action_memory else R.string.automation_action_prompt)
                },
            )
        })
    }
    CardGroup(title = { Text(stringResource(R.string.automation_execution_label)) }) {
        item(headlineContent = {
            SegmentedChoiceRow(
                options = ExecutionTypes,
                selected = task.execution.takeIf { executionSelected },
                onSelect = onPick,
                label = { executionLabel(it) },
            )
        })
        item(
            headlineContent = { Text(stringResource(R.string.automation_position_label)) },
            supportingContent = { ExecutionPosition(options, onPosition) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.automation_return_label)) },
            supportingContent = {
                SegmentedChoiceRow(
                    options = ReturnOptions,
                    selected = options.returnResult,
                    onSelect = onReturn,
                    selectable = { options.canChangeReturn && (!it || options.canReturn) },
                    label = { stringResource(if (it) R.string.automation_return else R.string.automation_no_return) },
                )
            },
        )
    }
}

@Composable
private fun ExecutionPosition(options: ExecutionOptions, onPosition: (AutomationPosition) -> Unit) {
    if (options.usesTimeOnly) {
        Text(stringResource(R.string.automation_position_timed))
    } else {
        SegmentedChoiceRow(
            options = AutomationPosition.entries,
            selected = options.position,
            onSelect = onPosition,
            selectable = { options.canChangePosition },
            label = { stringResource(if (it == AutomationPosition.BEFORE_REPLY)
                R.string.automation_before_run else R.string.automation_after_run) },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun AutomationExecutionSectionPreview() {
    MineChatTheme {
        androidx.compose.foundation.layout.Column {
            ExecutionSection(AutomationTask("", "", anchorType = "", anchorId = ""), false, {}, {}, {}, {})
        }
    }
}
