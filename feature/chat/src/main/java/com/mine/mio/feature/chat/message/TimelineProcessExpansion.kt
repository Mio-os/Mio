package com.mine.mio.feature.chat.message

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import com.mine.mio.feature.chat.message.parts.ExpansionReadiness
import kotlin.math.roundToInt

internal data class TimelineProcessFace(val expanded: Boolean, val progress: Float, val readiness: ExpansionReadiness?)
private class ProcessExpansionRequest(val handle: ExpansionHandle, val before: Float) {
    val readiness = ExpansionReadiness()
}

internal class TimelineProcessState {
    constructor(groups: MutableState<List<String>> = mutableStateOf(emptyList()), steps: MutableState<List<String>> = mutableStateOf(emptyList())) {
        groupState = groups; stepState = steps
    }
    private val groupState: MutableState<List<String>>
    private val stepState: MutableState<List<String>>
    var expanded: List<String>
        get() = groupState.value
        set(value) { groupState.value = value }
    private val stepAdapters = mutableMapOf<String, MutableState<Boolean>>()
    fun step(key: String): MutableState<Boolean> = stepAdapters.getOrPut(key) {
        object : MutableState<Boolean> {
            override var value: Boolean
                get() = key in stepState.value
                set(value) { stepState.value = if (value) (stepState.value + key).distinct() else stepState.value - key }
            override fun component1() = value
            override fun component2(): (Boolean) -> Unit = { value = it }
        }
    }
    private val requests = mutableStateMapOf<String, ProcessExpansionRequest>()
    var faces: Map<String, TimelineProcessFace> by mutableStateOf(emptyMap())
    fun toggle(id: String, scroll: MessageScrollController) {
        scroll.interact()
        requests.remove(id)?.handle?.cancel()
        if (id in expanded) expanded = expanded - id else {
            val before = scroll.list.layoutInfo.lastItemOverhangPx(scroll.bottomPadding) ?: 0f
            scroll.beginExpansion()?.let { requests[id] = ProcessExpansionRequest(it, before) }
            expanded = expanded + id
        }
    }
    @Composable
    fun bind(ids: Set<String>, scroll: MessageScrollController) {
        val result = LinkedHashMap<String, TimelineProcessFace>()
        for (id in ids) key(id) {
            val open = id in expanded
            val progress by animateFloatAsState(if (open) 1f else 0f, tween(220), label = "processExpansion")
            val request = requests[id]
            result[id] = TimelineProcessFace(open, progress, request?.readiness)
            if (request != null) LaunchedEffect(request, progress, request.readiness.ready) {
                withFrameNanos { }
                request.readiness.seal()
                if (!request.readiness.ready) request.handle.onPendingContent()
                else if (progress == 1f) {
                    val after = scroll.list.layoutInfo.lastItemOverhangPx(scroll.bottomPadding) ?: request.before
                    request.handle.onMeasured(after - request.before)
                    request.handle.finish()
                    requests.remove(id)
                }
            }
        }
        faces = result
    }
}

@Composable
internal fun rememberTimelineProcesses(sessionId: String, requiredGroups: Set<String>, requiredSteps: Set<String>): TimelineProcessState {
    val groups = rememberSaveable(sessionId) { mutableStateOf(requiredGroups.toList()) }
    val steps = rememberSaveable(sessionId) { mutableStateOf(requiredSteps.toList()) }
    return remember(sessionId) { TimelineProcessState(groups, steps) }
}

internal fun Modifier.processReveal(progress: Float): Modifier = if (progress == 1f) this else
    clipToBounds().layout { measurable, constraints ->
        val item = measurable.measure(constraints)
        layout(item.width, (item.height * progress).roundToInt()) { item.placeRelative(0, 0) }
    }
