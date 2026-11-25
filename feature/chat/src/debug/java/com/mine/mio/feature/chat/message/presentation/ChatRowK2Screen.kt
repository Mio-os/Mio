package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.rememberSurfaceEngine
import com.mine.mio.feature.chat.message.MessageFollowEffect
import com.mine.mio.feature.chat.message.MessageInteraction
import com.mine.mio.feature.chat.message.StreamEntryScope
import com.mine.mio.feature.chat.message.StreamTailPlacement
import com.mine.mio.feature.chat.message.lastItemOverhangPx
import com.mine.mio.feature.chat.message.messageLongPress
import com.mine.mio.feature.chat.message.rememberMessageScrollInputModifier
import com.mine.mio.feature.chat.message.streamBlockEntry
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

private val SampleInset = 12.dp
private val SampleStatusHeight = 48.dp

@Composable
internal fun ChatRowK2Screen(state: ChatRowK2State) {
    K2Lifecycle(state)
    val fixture = remember(state.scene, state.appended) { state.fixture }
    val haze = remember { HazeState() }
    val engine = rememberSurfaceEngine(state.styleMode)
    val style = engine.surface(SurfaceSlot.AssistantBubble, haze)
    var facts by remember { mutableStateOf<SurfaceSampleFacts?>(null) }
    var registered by remember { mutableStateOf(0) }
    LaunchedEffect(state.list, state.interaction) {
        snapshotFlow { (state.list.layoutInfo to state.interaction.active) to state.interaction.selection.selectedTexts }.collect {
            withFrameNanos { }
            registered = state.interaction.selection.getSelectableTexts().size
        }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        ChatRowK2Controls(state)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            var sourceBounds by remember { mutableStateOf(emptyList<Rect>()) }
            val colors = listOf(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.tertiaryContainer)
            Box(Modifier.fillMaxSize().hazeSource(haze).drawBehind {
                drawRect(Brush.linearGradient(colors))
            }.onPlaced { sourceBounds = listOf(Rect(Offset.Zero, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()))) })
            if (state.away) Text("页面已离场，可继续追加数据后返回", Modifier.padding(SampleInset))
            else key(state.epoch) { ChatRowSurfaceSample(fixture.rows, state.list, state.mode, style, haze,
                Modifier.fillMaxSize(), onFacts = { facts = it }, observedSourceBounds = sourceBounds) {
                K2Rows(state, fixture) { row, content ->
                    SurfaceSampleRow(row, state.mode, style, haze) { content() }
                }
            } }
        }
        Text("注册 $registered · 选中 ${state.interaction.selection.selectedTexts.sumOf { it.length }} 字\n" +
            "表面 ${facts?.surfaceHosts ?: 0} · 模糊宿主 ${facts?.effectHosts ?: 0} · 恢复 ${state.receipt != null}",
            Modifier.fillMaxWidth().height(SampleStatusHeight), maxLines = 2)
    }
}

@Composable
private fun K2Rows(state: ChatRowK2State, fixture: K2Fixture, decorate: @Composable (ChatRow, @Composable () -> Unit) -> Unit) {
    val viewport = remember(state.list) { arrayOfNulls<LayoutCoordinates>(1) }
    val scope = rememberCoroutineScope()
    val placement = remember(state.scroll, scope) { StreamTailPlacement(state.scroll, scope) }
    val input = rememberMessageScrollInputModifier(state.scroll.input)
    SideEffect { state.bridge.onPresentationPublished(fixture.revision) }
    MessageFollowEffect(state.scroll, 0)
    ChatRowSelectionSample(fixture.rows, fixture.messages, fixture.bodies, state.list, state.interaction,
        Modifier.fillMaxSize().then(input).onPlaced { viewport[0] = it }.chatPageLayout(state.bridge) { receipt ->
            state.receipt = receipt
            val overhang = state.list.layoutInfo.lastItemOverhangPx(state.list.layoutInfo.afterContentPadding.toFloat())
            if (overhang != null) state.scroll.follow.resolveReturn(overhang)
            state.scroll.follow.finishHomeCatchUp()
        }, userScrollEnabled = false,
        rowModifier = { Modifier.padding(SampleInset) }, rowDecoration = { row, content ->
            val press = if (row.payload is RowPayload.PlainTextPayload && state.interaction.active !is MessageInteraction.Selecting)
                messageLongPress { anchor, point ->
                    state.select(row, anchor, point)
            } else Modifier
            val epoch = state.foreground.value
            val entry = if (row.key in state.entryKeys && epoch != null)
                remember(placement, row.key, epoch) { StreamEntryScope(placement, row.key.toString(), state.foreground, epoch) } else null
            val entryModifier = if (entry == null) Modifier else Modifier.streamBlockEntry(entry)
            Box(entryModifier.then(press).onGloballyPositioned { coordinates ->
                val parent = viewport[0]
                if (row.key in state.entryKeys && coordinates.size.height > 0 && parent?.isAttached == true) {
                    val top = parent.localPositionOf(coordinates, Offset.Zero).y
                    state.firstPlacements.putIfAbsent(row.key, ChatRowK2State.Geometry(top, top + coordinates.size.height, parent.size.height))
                }
            }.chatRowPlacement(row, state.bridge, { viewport[0] })) { decorate(row, content) }
        })
}

@Composable
private fun K2Lifecycle(state: ChatRowK2State) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, state) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) state.depart()
            if (event == Lifecycle.Event.ON_START) state.returnToPage()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

@Preview
@Composable
private fun ChatRowK2Preview() { MioTheme { ChatRowK2Screen(remember { ChatRowK2State() }) } }
