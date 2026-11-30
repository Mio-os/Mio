package com.mine.mio.feature.chat

import com.mine.mio.core.model.InterventionStep
import com.mine.mio.core.model.RunIntervention
import com.mine.mio.core.model.RunPhase
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StepContext
import com.mine.mio.core.model.StepReplyAction

internal data class ListedStep(val phase: RunPhase, val step: InterventionStep) {
    val id get() = step.id

    fun atPhase(target: RunPhase): ListedStep {
        if (phase == target) return this
        val next = if (target == RunPhase.BEFORE_MAIN) step.copy(
            replyAction = StepReplyAction.NONE,
            context = if (step.context == StepContext.REPLY) StepContext.NONE else step.context,
        ) else step
        return ListedStep(target, next)
    }
}

// Older configurations store only the order within each phase.
internal fun List<RunIntervention>.listedSteps(): List<ListedStep> =
    sortedBy { it.phase.ordinal }.flatMap { stage -> stage.steps.map { ListedStep(stage.phase, it) } }
        .sortedBy { it.step.listPosition ?: Int.MAX_VALUE }

internal fun SessionConfig.editSteps(edit: (List<ListedStep>) -> List<ListedStep>): SessionConfig {
    val original = runInterventions.listedSteps()
    val changed = edit(original)
    if (original == changed) return this
    val byPhase = changed.mapIndexed { index, row -> row.copy(step = row.step.copy(listPosition = index)) }
        .groupBy({ it.phase }, { it.step })
    val stages = RunPhase.entries.map { phase ->
        val previous = runInterventions.find { it.phase == phase } ?: RunIntervention(phase)
        previous.copy(steps = byPhase[phase].orEmpty())
    }.filter { it.steps.isNotEmpty() }
    return copy(runInterventions = stages)
}

// Keep concurrent additions in their slots and ignore rows deleted since the drag started.
internal fun List<ListedStep>.inOrder(order: List<String>): List<ListedStep> {
    if (order.isEmpty()) return this
    val byId = associateBy { it.id }
    val moved = order.toSet()
    val sorted = moved.mapNotNull(byId::get).iterator()
    return map { if (it.id in moved) sorted.next() else it }
}
