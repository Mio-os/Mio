package com.mine.minechat.core.comfyeditor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.comfy.*
import kotlinx.serialization.json.*

@Composable
internal fun ComfyCanvas(doc: ComfyWorkflow, selected: String?, select: (String?) -> Unit, move: (String,NodePoint) -> Unit) {
    var pan by remember(doc.original, doc.nodes.keys.firstOrNull()) { mutableStateOf(Offset(
        20f - (doc.positions.values.minOfOrNull { it.x } ?: 0f)*0.75f,
        20f - (doc.positions.values.minOfOrNull { it.y } ?: 0f)*0.75f)) }
    var scale by remember { mutableFloatStateOf(0.75f) }
    val current by rememberUpdatedState(doc)
    val onMove by rememberUpdatedState(move)
    val colors = MaterialTheme.colorScheme
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 16f } }
    val sizes = remember(doc.original) {
        (doc.original?.get("nodes") as? JsonArray).orEmpty().associate { raw ->
            val n = raw.jsonObject
            fun side(index: Int, fallback: Float): Float {
                val size = n["size"]
                val value = (size as? JsonArray)?.getOrNull(index) ?: (size as? JsonObject)?.get(index.toString())
                return (value as? JsonPrimitive)?.floatOrNull?.takeIf { it > 0 } ?: fallback
            }
            n.text("id") to Size(side(0,198f),side(1,70f))
        }
    }
    val currentSizes by rememberUpdatedState(sizes)
    fun hit(screen: Offset): String? {
        val p = (screen - pan) / scale
        return current.nodes.keys.lastOrNull {
            val pos = current.positions[it] ?: NodePoint(0f,0f)
            val size = currentSizes[it] ?: Size(198f,70f)
            p.x in pos.x..pos.x+size.width && p.y in pos.y..pos.y+size.height
        }
    }
    Canvas(Modifier.fillMaxWidth().height(300.dp).background(colors.surfaceContainerLow)
        .pointerInput(Unit) { detectTapGestures { select(hit(it)) } }
        .pointerInput(Unit) {
            awaitEachGesture {
                val first = awaitFirstDown(false)
                val id = hit(first.position)
                do {
                    val ev = awaitPointerEvent()
                    val delta = ev.calculatePan()
                    if (ev.changes.count { it.pressed } > 1) {
                        val focus = ev.calculateCentroid(useCurrent = false)
                        val next = (scale * ev.calculateZoom()).coerceIn(0.15f, 3f)
                        pan = focus - (focus-pan)*(next/scale) + delta
                        scale = next
                    } else if (delta != Offset.Zero && id != null) {
                        val p = current.positions[id] ?: NodePoint(0f,0f)
                        onMove(id,NodePoint(p.x+delta.x/scale,p.y+delta.y/scale))
                    } else pan += delta
                    if (delta != Offset.Zero || ev.changes.size > 1) ev.changes.forEach { it.consume() }
                } while (ev.changes.any { it.pressed })
            }
        }) {
        withTransform({ translate(pan.x,pan.y); scale(scale,scale,Offset.Zero) }) {
            for (raw in (doc.original?.get("groups") as? JsonArray).orEmpty()) {
                val group = raw.jsonObject
                val bounds = (group["bounding"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.floatOrNull }
                if (bounds.size == 4 && bounds[2] > 0 && bounds[3] > 0) {
                    drawRect(colors.secondaryContainer.copy(alpha=.45f),Offset(bounds[0],bounds[1]),Size(bounds[2],bounds[3]))
                    paint.color=colors.onSurfaceVariant.toArgb()
                    drawContext.canvas.nativeCanvas.drawText(group.text("title").orEmpty(),bounds[0]+8,bounds[1]+20,paint)
                }
            }
            for ((id,b) in doc.positions) if (id in doc.nodes) for (input in doc.inputs(id).values) {
                val a = doc.positions[input.linkSource()] ?: continue
                drawLine(colors.outline, Offset(a.x+(sizes[input.linkSource()]?.width ?: 198f),a.y+35), Offset(b.x,b.y+35),3f)
            }
            for ((id,p) in doc.positions) if (id in doc.nodes) {
                drawRoundRect(if (id == selected) colors.primaryContainer else colors.surfaceContainerHighest,
                    Offset(p.x,p.y), sizes[id] ?: Size(198f,70f), CornerRadius(10f))
                paint.color = colors.onSurface.toArgb()
                drawContext.canvas.nativeCanvas.drawText(doc.type(id).take(21),p.x+8,p.y+27,paint)
                drawContext.canvas.nativeCanvas.drawText("#"+id,p.x+8,p.y+53,paint)
            }
        }
    }
}
