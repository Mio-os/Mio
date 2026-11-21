package com.mine.minechat.core.comfyeditor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.mine.minechat.core.comfy.*
import kotlinx.serialization.json.*

internal const val HeaderHeight = 48f
internal const val PortRowHeight = 32f
internal const val FooterHeight = 28f
internal const val PortInset = 9f

internal data class Socket(val node: String, val name: String, val type: String, val slot: Int, val output: Boolean)
internal data class Wire(val from: Socket, val to: Socket)
internal data class GraphCard(val id: String, val type: String, val title: String, val summary: String,
    val inputs: List<Socket>, val outputs: List<Socket>, val width: Float, val height: Float, val textScale: Float) {
    inline fun forEachPort(action: (Socket) -> Unit) {
        inputs.forEach(action)
        outputs.forEach(action)
    }
    val headerHeight get() = HeaderHeight * textScale
    val rowHeight get() = PortRowHeight * textScale
    val footerHeight get() = FooterHeight * textScale
    fun anchor(port: Socket): Offset = Offset(if (port.output) width-PortInset else PortInset,
        headerHeight+(port.slot+.5f)*rowHeight)
}

internal class ComfyGraphLayout(doc: ComfyWorkflow, definitions: JsonObject,
    private val textScale: Float = 1f, private val measureLabel: (String) -> Float = { name -> name.fold(0f) { width, char -> width + if (char.code > 127) 14f else 8f } }) {
    private val labelWidths = mutableMapOf<String, Float>()
    private val originals = (doc.original?.get("nodes") as? JsonArray).orEmpty().map { it.jsonObject }.associateBy { it.text("id") }
    private val links = doc.nodes.keys.flatMap { id -> doc.inputs(id).mapNotNull { (field,value) ->
        val src = value.linkSource() ?: return@mapNotNull null
        Link(src,value.jsonArray[1].jsonPrimitive.int,id,field)
    } }
    private data class Link(val src: String,val slot: Int,val dst: String,val field: String)
    private val usedOutputs = links.groupBy { it.src }
    val cards = doc.nodes.keys.associateWith { id ->
        val type = doc.type(id)
        val original = originals[id]
        val definition = definitions[type] as? JsonObject
        val spec = ComfyNodes.catalog[type]
        val sockets = linkedMapOf<String,String>()
        spec?.sockets?.let(sockets::putAll)
        val groups = definition?.get("input") as? JsonObject
        for (group in listOf("required","optional")) for ((name,raw) in (groups?.get(group) as? JsonObject).orEmpty()) {
            val parts = raw as? JsonArray ?: continue
            val kind = (parts.firstOrNull() as? JsonPrimitive)?.content ?: continue
            val force = (parts.getOrNull(1) as? JsonObject)?.text("forceInput") == "true"
            if (force || (kind !in widgetTypes && '.' !in name)) sockets[name] = kind
        }
        for (entry in (original?.get("inputs") as? JsonArray).orEmpty()) {
            val slot = entry.jsonObject
            slot.text("name")?.let { sockets[it] = slot.text("type")?.takeUnless { t -> t=="*" } ?: sockets[it] ?: "*" }
        }
        for ((name,value) in doc.inputs(id)) if (value.linkSource()!=null) sockets.putIfAbsent(name,"*")
        val inputs = sockets.entries.mapIndexed { i,(name,kind) -> Socket(id,name,kind,i,false) }
        val stored = (original?.get("outputs") as? JsonArray).orEmpty().map { it.jsonObject }
        val remote = (definition?.get("output") as? JsonArray).orEmpty()
        val names = (definition?.get("output_name") as? JsonArray).orEmpty()
        val count = maxOf(stored.size,remote.size,spec?.outputs?.size ?: 0,(usedOutputs[id]?.maxOfOrNull { it.slot } ?: -1)+1)
        val outputs = List(count) { i ->
            val saved = stored.getOrNull(i)
            val kind = saved?.text("type")?.takeUnless { it == "*" } ?: (remote.getOrNull(i) as? JsonPrimitive)?.content
                ?: spec?.outputs?.getOrNull(i) ?: "*"
            val name = saved?.text("label") ?: saved?.text("name")?.takeUnless { it==kind || it=="*" }
                ?: (names.getOrNull(i) as? JsonPrimitive)?.content?.takeUnless { it==kind }
                ?: if (type == "WanImageToVideo") listOf("positive","negative","latent").getOrNull(i) else null
            Socket(id,name?.takeIf { it.isNotBlank() } ?: kind,kind,i,true)
        }.let { list -> list.map { p -> if (list.count { it.name==p.name } > 1) p.copy(name=p.name+" ["+p.slot+"]") else p } }
        fun extent(ports: List<Socket>) = ports.maxOfOrNull { labelWidths.getOrPut(it.name) { measureLabel(it.name) } } ?: 0f
        fun dimension(index: Int): Float {
            val size = original?.get("size")
            val value = (size as? JsonArray)?.getOrNull(index) ?: (size as? JsonObject)?.get(index.toString())
            return (value as? JsonPrimitive)?.floatOrNull ?: 0f
        }
        val width = maxOf(244f, dimension(0), 54f+extent(inputs)+extent(outputs))
        val height = maxOf(dimension(1),(HeaderHeight+maxOf(inputs.size,outputs.size)*PortRowHeight+FooterHeight)*textScale)
        val title = (doc.node(id)["_meta"] as? JsonObject)?.text("title") ?: original?.text("title") ?: titles[type] ?: definition?.text("display_name") ?: type
        val summary = doc.inputs(id).filterValues { it is JsonPrimitive }.entries.take(2)
            .joinToString(" · ") { (k,v) -> k+" "+v.jsonPrimitive.content }
        GraphCard(id,type,title,summary,inputs,outputs,width,height,textScale)
    }
    val wires = links.mapNotNull {
        val from = cards[it.src]?.outputs?.getOrNull(it.slot) ?: return@mapNotNull null
        val to = cards[it.dst]?.inputs?.find { port -> port.name == it.field } ?: return@mapNotNull null
        Wire(from,to)
    }
    val wired = buildSet {
        for (wire in wires) {
            add(wire.from)
            add(wire.to)
        }
    }
    private val hitOrder = cards.values.reversed()

    fun newCard(type: String, definitions: JsonObject): GraphCard {
        val doc = ComfyWorkflow().add(type, NodePoint(0f, 0f))
        return ComfyGraphLayout(doc, definitions, textScale, measureLabel).cards.values.single()
    }

    fun hit(point: Offset, radius: Float, position: (String)->Offset): Socket? {
        var nearest: Socket? = null
        var distance = radius*radius
        for (card in hitOrder) {
            val local = point-position(card.id)
            if (!(local.x >= -radius && local.x < card.width + radius &&
                    local.y >= -radius && local.y < card.height + radius)) continue
            card.forEachPort { p ->
                val d = (local-card.anchor(p)).getDistanceSquared()
                if (d < distance) { nearest=p; distance=d }
            }
            if (nearest != null) return nearest
            if (Rect(0f,0f,card.width,card.height).contains(local)) {
                // The visible field name is part of the target as well as its dot.
                card.forEachPort { p ->
                    val anchor = card.anchor(p)
                    val inward = (local.x - anchor.x) * if (p.output) -1f else 1f
                    val width = labelWidths.getValue(p.name) + 12f
                    if (inward in 0f..width && kotlin.math.abs(local.y-anchor.y) < card.rowHeight/2) return p
                }
                break
            }
        }
        return nearest
    }

    companion object {
        private val titles = mapOf("CheckpointLoaderSimple" to "加载模型", "CLIPTextEncode" to "文本编码",
            "EmptyLatentImage" to "空潜空间", "KSampler" to "采样器", "VAEDecode" to "VAE 解码",
            "SaveImage" to "保存图片", "LoadImage" to "加载图片", "VAEEncode" to "VAE 编码",
            "UNETLoader" to "加载扩散模型", "CLIPLoader" to "加载文本编码器", "VAELoader" to "加载 VAE",
            "ModelSamplingSD3" to "采样偏移", "EmptyHunyuanLatentVideo" to "空视频潜空间",
            "CLIPVisionLoader" to "加载视觉编码器", "CLIPVisionEncode" to "视觉编码",
            "WanImageToVideo" to "首帧图生视频", "CreateVideo" to "合成视频", "SaveVideo" to "保存视频")

        fun importDocument(source: String, definitions: JsonObject): ComfyWorkflow {
            val raw = Json.parseToJsonElement(source).jsonObject
            val doc = WorkflowImport.read(raw, definitions)
            // Canvas documents and previously positioned MineChat documents already have an authored layout.
            if (doc.original != null || ("positions" in raw && raw["nodes"] is JsonObject)) return doc
            val cards = ComfyGraphLayout(doc, definitions).cards
            val positions = mutableMapOf<String, NodePoint>()
            var x = 0f
            for (column in doc.positions.entries.groupBy { it.value.x }.toSortedMap().values) {
                var y = 0f
                for ((id, _) in column.sortedBy { it.value.y }) {
                    positions[id] = NodePoint(x,y)
                    y += cards.getValue(id).height + 48f
                }
                x += column.maxOf { cards.getValue(it.key).width } + 80f
            }
            return doc.copy(positions = positions)
        }

        private val widgetTypes = setOf("INT","FLOAT","STRING","BOOLEAN","COMBO","DYNAMICCOMBO","DYNAMIC_COMBO")
    }
}
