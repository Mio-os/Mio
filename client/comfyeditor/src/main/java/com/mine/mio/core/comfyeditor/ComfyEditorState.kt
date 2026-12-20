package com.mine.mio.core.comfyeditor

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.Size
import com.mine.mio.core.comfy.*
import kotlinx.serialization.json.*

internal class ComfyEditorState(initial: ComfyWorkflow) {
    // API-only extensions can lose their only known port when the last cable is removed.
    // Keep the observed canvas slots with the draft, also for existing saved API profiles.
    private fun ComfyWorkflow.withSocketLayout() =
        if (original == null && nodes.keys.any { type(it) !in ComfyNodes.catalog })
            copy(original = canvasJson()) else this

    var doc by mutableStateOf(initial.withSocketLayout())
    var selected by mutableStateOf<String?>(null)
    var inspecting by mutableStateOf(false)
    var inspectField by mutableStateOf<String?>(null)
    var addingAt by mutableStateOf<Offset?>(null)
    var minimapExpanded by mutableStateOf(false)
    var error by mutableStateOf("")
    var undo by mutableStateOf<ComfyWorkflow?>(null)
    var armed by mutableStateOf<Socket?>(null)
    var pointer by mutableStateOf<Offset?>(null)
    var pan by mutableStateOf(Offset.Zero)
    var zoom by mutableFloatStateOf(.9f)
    var viewport by mutableStateOf(Size.Zero)
    var centerOnOpen = true
    var moving by mutableStateOf<String?>(null)
    var delta by mutableStateOf(Offset.Zero)

    fun openInspector(nodeId: String, field: String? = null) {
        selected = nodeId
        inspectField = field
        inspecting = true
    }

    fun closeInspector() {
        inspecting = false
        inspectField = null
    }
    fun position(id: String): Offset {
        val p = doc.positions[id] ?: NodePoint(0f,0f)
        return Offset(p.x,p.y) + if (moving == id) delta else Offset.Zero
    }
    fun resize(size: Size) {
        if (size.isEmpty()) return
        if (!viewport.isEmpty()) pan += size.center - viewport.center
        viewport = size
    }
    fun world(screen: Offset) = (screen-pan)/zoom
    fun transform(focus: Offset, shift: Offset, factor: Float) {
        val before = world(focus)
        zoom = (zoom*factor).coerceIn(.12f,2.5f)
        pan = focus+shift-before*zoom
    }
    fun fit(layout: ComfyGraphLayout, initial: Boolean = false) {
        if (viewport.isEmpty() || layout.cards.isEmpty()) return
        val cards = layout.cards.values
        val minX = cards.minOf { position(it.id).x }
        val minY = cards.minOf { position(it.id).y }
        val maxX = cards.maxOf { position(it.id).x+it.width }
        val maxY = cards.maxOf { position(it.id).y+it.height }
        val spanW = (maxX - minX).coerceAtLeast(1f)
        val spanH = (maxY - minY).coerceAtLeast(1f)
        val rawZoom = minOf((viewport.width - 32f) / spanW, (viewport.height - 110f) / spanH, 1.1f)
        zoom = (if (rawZoom.isFinite()) rawZoom else .9f).coerceIn(.12f, 2.5f)
        var center = Offset((minX+maxX)/2,(minY+maxY)/2)
        if (initial && zoom < .75f) {
            val card = cards.first()
            zoom = minOf(.9f,(viewport.width-32)/card.width).coerceAtLeast(.3f)
            center = position(card.id)+Offset(card.width/2,card.height/2)
        }
        pan = Offset(viewport.width/2,viewport.height*.44f)-center*zoom
    }
    fun addNode(type: String, near: Offset, layout: ComfyGraphLayout, definitions: JsonObject) {
        val added = doc.add(type, NodePoint(near.x, near.y), ComfyCatalogMeta.defaultsFor(type, definitions))
        val id = added.nodes.keys.last()
        val card = layout.newCard(type, definitions)
        val extent = Size(card.width, card.height)
        val wanted = near - Offset(extent.width / 2, extent.height / 2)
        val occupied = layout.cards.values.map { other ->
            Rect(position(other.id), Size(other.width, other.height)).inflate(20f)
        }
        val candidates = sequence {
            yield(wanted)
            for (rect in occupied) {
                yield(Offset(rect.right, rect.top + 20f))
                yield(Offset(rect.left + 20f, rect.bottom))
            }
        }
        val location = candidates.filter { p -> occupied.none { it.overlaps(Rect(p, extent)) } }
            .minByOrNull { (it - wanted).getDistanceSquared() }
            ?: wanted
        doc = added.copy(positions = added.positions + (id to NodePoint(location.x, location.y)))
        selected = id
        addingAt = null
        if (!viewport.isEmpty()) {
            val center = location + Offset(extent.width / 2, extent.height / 2)
            val screen = pan + center * zoom
            if (screen.x !in 0f..viewport.width || screen.y !in 0f..viewport.height*.8f)
                pan = Offset(viewport.width / 2, viewport.height*.43f) - center*zoom
        }
    }

    fun cancelConnection() { armed=null; pointer=null }
    fun compatible(from: Socket,to: Socket) = from.output && !to.output && from.node!=to.node &&
        (from.type==to.type || from.type=="*" || to.type=="*" || from.type.split(',').any { it.trim() in to.type.split(',').map(String::trim) })

    fun tap(port: Socket) {
        val first = armed
        if (first == null || first.output == port.output) {
            armed = port.takeUnless { it == first }
            pointer = null
        } else if (first.output) finish(port)
        else { armed=port; finish(first) }
    }
    fun dragPort(source: Socket, point: Offset) { armed=source; pointer=point }
    fun finish(target: Socket?) {
        val source = armed
        cancelConnection()
        if (source==null || target==null) return
        if (!compatible(source,target)) { error="请选择类型匹配的输入端口"; return }
        try { doc=doc.connect(source.node,source.slot,target.node,target.name); error="" }
        catch (e: IllegalArgumentException) { error=e.message.orEmpty() }
    }
    fun finishMove() {
        val id=moving
        if (id!=null && delta!=Offset.Zero) {
            val p=position(id)
            doc=doc.copy(positions=doc.positions+(id to NodePoint(p.x,p.y)))
        }
        moving=null; delta=Offset.Zero
    }
    fun replace(graph: ComfyWorkflow) {
        doc=graph.withSocketLayout(); selected=null; inspecting=false; inspectField=null; moving=null; delta=Offset.Zero
        cancelConnection(); centerOnOpen=true; error=""
    }
    fun disconnect(id: String,field: String) {
        val inputs = doc.inputs(id).toMutableMap()
        inputs.remove(field)
        ComfyNodes.catalog[doc.type(id)]?.defaults?.get(field)?.let { inputs[field]=it }
        doc=doc.copy(nodes=doc.nodes.with(id,doc.node(id).with("inputs",JsonObject(inputs))))
    }
}
