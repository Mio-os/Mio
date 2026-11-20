package com.mine.minechat.core.comfyeditor

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import com.mine.minechat.core.comfy.*
import com.mine.minechat.core.designsystem.component.graphPortGestures
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.extendColors
import kotlinx.serialization.json.*
import kotlin.math.*

private val WireStroke = Stroke(width = 2.4f, cap = StrokeCap.Round)

@Composable
internal fun ComfyCanvas(state: ComfyEditorState, layout: ComfyGraphLayout) {
    val current by rememberUpdatedState(layout)
    val density=LocalDensity.current.density
    fun world(px: Offset) = state.world(px/density)
    fun hit(px: Offset) = current.hit(world(px),23f/state.zoom,state::position)
    Box(Modifier.fillMaxSize().clipToBounds().background(MaterialTheme.colorScheme.surfaceContainerLow)
        .onSizeChanged { state.resize(Size(it.width/density,it.height/density)) }) {
        LaunchedEffect(state.viewport,state.centerOnOpen,layout) {
            if (state.centerOnOpen && !state.viewport.isEmpty() && layout.cards.isNotEmpty()) {
                state.fit(layout,initial=true); state.centerOnOpen=false
            }
        }
        Box(Modifier.fillMaxSize().graphPortGestures(
            isOutput={ p: Socket -> p.output }, hitPort={ px,_ -> hit(px) },
            onTap=state::tap, onDrag={ p,px,_ -> state.dragPort(p,world(px)) },
            onRelease={ state.finish(state.pointer?.let { current.hit(it,23f/state.zoom,state::position) }) },
            onCancel=state::cancelConnection,
        ).canvasGestures(state) { current }) {
            ComfyWires(state,layout)
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalLayoutDirection provides LayoutDirection.Ltr
            ) { GraphCards(state,layout) }
        }
        if (state.error.isNotEmpty()) {
            Snackbar(Modifier.align(Alignment.TopCenter).padding(Dimens.spacingM),
                action={TextButton(onClick={state.error=""}) { Text("关闭") }}) { Text(state.error) }
            LaunchedEffect(state.error) { kotlinx.coroutines.delay(5000);state.error="" }
        } else if (layout.cards.isNotEmpty()) {
            Surface(Modifier.align(Alignment.TopStart).padding(Dimens.spacingM),
                shape=MaterialTheme.shapes.small,color=MaterialTheme.colorScheme.surfaceContainerHigh) {
                Text(layout.cards.size.toString()+" 个节点 · "+layout.wires.size+" 条连线",
                    Modifier.padding(horizontal=Dimens.spacingS,vertical=Dimens.spacingXs),
                    style=MaterialTheme.typography.labelSmall)
            }
        }
        Row(Modifier.align(Alignment.BottomStart).padding(start=Dimens.pageSideInset,bottom=Dimens.segmentTabClearance)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh,MaterialTheme.shapes.medium),
            verticalAlignment=Alignment.CenterVertically) {
            TextButton(onClick={state.transform(state.viewport.center,Offset.Zero,.8f)}) { Text("−") }
            ZoomLabel(state)
            TextButton(onClick={state.transform(state.viewport.center,Offset.Zero,1.25f)}) { Text("+") }
            TextButton(onClick={state.fit(layout)}) { Text("全图") }
        }
    }
}

@Composable
private fun ZoomLabel(state: ComfyEditorState) {
    Text((state.zoom * 100).roundToInt().toString() + "%", style = MaterialTheme.typography.labelMedium)
}

private fun Modifier.canvasGestures(state: ComfyEditorState, layout: ()->ComfyGraphLayout) =
    pointerInput(state) {
        var lastTap=0L
        var lastPoint=Offset.Unspecified
        awaitEachGesture {
            val down=awaitFirstDown(requireUnconsumed=false)
            if (!down.isConsumed) {
                val start=state.world(down.position/density)
                val node=layout().cards.values.lastOrNull { c ->
                    Rect(state.position(c.id),Size(c.width,c.height)).contains(start)
                }
                var moved=false
                var transformed=false
                try {
                    do {
                        val event=awaitPointerEvent()
                        val pointer=event.changes.firstOrNull { it.id==down.id }
                        if (event.changes.count { it.pressed }>1) {
                            transformed=true; state.finishMove(); state.cancelConnection()
                            state.transform(event.calculateCentroid(false)/density,event.calculatePan()/density,event.calculateZoom())
                        } else if (!transformed && pointer!=null) {
                            val delta=pointer.position-down.position
                            if (delta.getDistance()>viewConfiguration.touchSlop) moved=true
                            if (moved) {
                                if (node==null) state.pan+=pointer.positionChange()/density
                                else { state.moving=node.id; state.delta=delta/(density*state.zoom) }
                            } else if (!pointer.pressed) {
                                state.cancelConnection()
                                if (node!=null) { state.selected=node.id; state.inspecting=true }
                                else if (pointer.uptimeMillis-lastTap in 1..viewConfiguration.doubleTapTimeoutMillis &&
                                    lastPoint.isSpecified && (pointer.position-lastPoint).getDistance()<viewConfiguration.touchSlop*2) {
                                    state.addingAt=start; lastTap=0L
                                } else { lastTap=pointer.uptimeMillis; lastPoint=pointer.position }
                            }
                        }
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                    state.finishMove()
                } finally { state.moving=null; state.delta=Offset.Zero }
            }
        }
    }

@Composable
private fun GraphCards(state: ComfyEditorState, layout: ComfyGraphLayout) {
    val cards = remember(state, layout) {
        derivedStateOf {
            val end = Offset(state.viewport.width, state.viewport.height)
            val visible = Rect(state.world(Offset.Zero), state.world(end)).inflate(30f)
            layout.cards.values.filter { visible.overlaps(Rect(state.position(it.id), Size(it.width, it.height))) }
        }
    }.value
    Layout(content={ for (card in cards) key(card.id) { ComfyNodeCard(card,layout.wired,state) } },
        modifier=Modifier.fillMaxSize()) { measurables,constraints ->
        val measured=measurables.map { it.measure(Constraints()) }
        layout(constraints.maxWidth,constraints.maxHeight) {
            measured.forEachIndexed { index,item ->
                val point=(state.pan+state.position(cards[index].id)*state.zoom)*density
                item.placeWithLayer(point.x.roundToInt(),point.y.roundToInt()) {
                    transformOrigin=TransformOrigin(0f,0f); scaleX=state.zoom; scaleY=state.zoom
                }
            }
        }
    }
}

@Composable
private fun ComfyWires(state: ComfyEditorState, layout: ComfyGraphLayout) {
    val grid=MaterialTheme.colorScheme.outlineVariant
    val groupColor=MaterialTheme.colorScheme.secondaryContainer
    val ink=MaterialTheme.colorScheme.onSurfaceVariant
    val groups=remember(state.doc.original) {
        (state.doc.original?.get("groups") as? JsonArray).orEmpty().mapNotNull {
            val b=(it.jsonObject["bounding"] as? JsonArray).orEmpty().mapNotNull { n->(n as? JsonPrimitive)?.floatOrNull }
            if(b.size==4 && b[2]>0 && b[3]>0) it.jsonObject.text("title").orEmpty() to Rect(Offset(b[0],b[1]),Size(b[2],b[3])) else null
        }
    }
    val paint=remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize=15f } }
    val wirePath by remember { lazy(LazyThreadSafetyMode.NONE) { Path() } }
    val extColors = MaterialTheme.extendColors
    Canvas(Modifier.fillMaxSize()) {
        val unit=density*state.zoom
        val origin=state.pan*density
        val step=(22f*unit).coerceAtLeast(12.dp.toPx())
        val radius = 1.dp.toPx()
        val firstY = (origin.y % step + step) % step
        var x=(origin.x%step+step)%step
        while(x<size.width) {
            var y = firstY
            while(y<size.height) { drawCircle(grid,radius,Offset(x,y)); y+=step }
            x+=step
        }
        withTransform({ translate(origin.x,origin.y); scale(unit,unit,Offset.Zero) }) {
            for((title,rect) in groups) {
                drawRect(groupColor.copy(alpha=.45f),rect.topLeft,rect.size)
                paint.color=ink.toArgb();drawContext.canvas.nativeCanvas.drawText(title,rect.left+8,rect.top+20,paint)
            }
            fun anchor(p: Socket)=state.position(p.node)+layout.cards.getValue(p.node).anchor(p)
            fun wire(a: Offset,b: Offset,color: Color) {
                val bend=(abs(b.x-a.x)*.5f).coerceIn(40f,160f)
                val path = wirePath
                path.rewind()
                path.moveTo(a.x, a.y)
                path.cubicTo(a.x + bend, a.y, b.x - bend, b.y, b.x, b.y)
                drawPath(path, color, style = WireStroke)
            }
            for(w in layout.wires) wire(anchor(w.from),anchor(w.to),socketColor(w.from.type, extColors))
            val src=state.armed
            val end=state.pointer
            if (src != null && src.node in layout.cards && end != null) {
                val target = layout.hit(end, 23f / state.zoom, state::position)
                val snapped = target?.takeIf { state.compatible(src,it) }?.let(::anchor)
                wire(anchor(src), snapped ?: end, socketColor(src.type, extColors))
            }
        }
    }
}
