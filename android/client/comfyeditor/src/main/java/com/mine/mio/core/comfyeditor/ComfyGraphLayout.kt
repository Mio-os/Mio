package com.mine.mio.core.comfyeditor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.mine.mio.core.comfy.*
import com.mine.mio.core.model.log.MineLog
import kotlinx.serialization.json.*

internal class ComfyGraphLayout(
    doc: ComfyWorkflow,
    definitions: JsonObject,
    private val textScale: Float = 1f,
    private val measureLabel: (String) -> Float = { name ->
        name.fold(0f) { width, char -> width + if (char.code > 127) 14f else 8f }
    },
) {
    private val labelWidths = mutableMapOf<String, Float>()
    private val validNodeIds = doc.nodes.entries.mapNotNull { (id, raw) ->
        if (raw is JsonObject) {
            id
        } else {
            MineLog.w(TAG, "跳过非对象节点（id=$id）")
            null
        }
    }
    private val originals = (doc.original?.get("nodes") as? JsonArray).orEmpty()
        .mapNotNull { elem ->
            val obj = elem as? JsonObject
            if (obj == null) {
                MineLog.w(TAG, "跳过非对象的 original.nodes 元素")
                null
            } else {
                val id = obj.text("id")
                if (id == null) {
                    MineLog.w(TAG, "跳过缺少 id 的 original.nodes 元素")
                    null
                } else {
                    id to obj
                }
            }
        }.toMap()
    private val links = validNodeIds.flatMap { id ->
        safeInputs(doc, id).mapNotNull { (field, value) ->
            val src = value.linkSource() ?: return@mapNotNull null
            val slot = (value as? JsonArray)?.getOrNull(1)?.let { (it as? JsonPrimitive)?.intOrNull }
            if (slot == null || slot < 0 || slot > MAX_OUTPUT_SLOT_INDEX) {
                MineLog.w(TAG, "跳过非法连线槽位（node=$id field=$field slot=$slot）")
                return@mapNotNull null
            }
            Link(src, slot, id, field)
        }
    }

    private data class Link(val src: String, val slot: Int, val dst: String, val field: String)

    private val usedOutputs = links.groupBy { it.src }
    private val exposedByField: Map<ComfyField, String> = buildMap {
        for (p in doc.parameters) for (t in p.targets) put(t, p.key)
    }

    val cards = validNodeIds.associateWith { id -> buildCard(doc, definitions, id) }

    val wires = links.mapNotNull {
        val from = cards[it.src]?.outputs?.getOrNull(it.slot) ?: return@mapNotNull null
        val to = cards[it.dst]?.inputs?.find { port -> port.name == it.field } ?: return@mapNotNull null
        Wire(from, to)
    }
    val wired = buildSet {
        for (wire in wires) {
            add(wire.from)
            add(wire.to)
        }
    }
    private val hitOrder = cards.values.reversed()

    private fun safeNode(doc: ComfyWorkflow, id: String): JsonObject? = doc.nodes[id] as? JsonObject

    private fun safeInputs(doc: ComfyWorkflow, id: String): JsonObject {
        val node = safeNode(doc, id) ?: return JsonObject(emptyMap())
        val inputs = node["inputs"] as? JsonObject
        if (inputs == null && "inputs" in node) {
            MineLog.w(TAG, "节点 inputs 非对象，已忽略（id=$id）")
        }
        return inputs ?: JsonObject(emptyMap())
    }

    private fun buildCard(doc: ComfyWorkflow, definitions: JsonObject, id: String): GraphCard {
        val nodeObj = safeNode(doc, id)
        val type = nodeObj?.text("class_type").orEmpty()
        val original = originals[id]
        val definition = definitions[type] as? JsonObject
        val spec = ComfyNodes.catalog[type]
        val inputs = resolveInputs(doc, id, original, definition, spec)
        val outputs = resolveOutputs(id, type, original, definition, spec)
        fun portWidth(name: String): Float = labelWidths.getOrPut(name) {
            maxOf(measureLabel(name), measureLabel(ComfyCatalogMeta.portDisplayName(name)))
        }
        val inExtent = inputs.maxOfOrNull { portWidth(it.name) } ?: 0f
        val outExtent = outputs.maxOfOrNull { portWidth(it.name) } ?: 0f
        val origWidth = dimension(original, 0)
        val origHeight = dimension(original, 1)
        val rawWidgets = buildWidgets(doc, id, type, definition, spec)
        val hasMultiline = rawWidgets.any { it.kind == WidgetKind.MULTILINE }
        val minWidth = if (hasMultiline) 268f else 244f
        val width = maxOf(minWidth, origWidth.coerceAtMost(380f), 54f + inExtent + outExtent)
        val portRows = maxOf(inputs.size, outputs.size)
        val headerH = HeaderHeight * textScale
        val topPad = PortTopPadding * textScale
        val portsH = portRows * PortRowHeight * textScale
        val gapBeforeWidgets = if (rawWidgets.isNotEmpty()) WidgetSectionGap * textScale else 0f
        val bottomPad = CardBottomPadding * textScale
        val (placedWidgets, widgetsTotalH) = placeWidgets(
            rawWidgets,
            startY = headerH + topPad + portsH + gapBeforeWidgets,
            origHeight = origHeight,
            baseHeightWithoutMultilineExtra = headerH + topPad + portsH + gapBeforeWidgets + bottomPad,
        )
        val naturalHeight = headerH + topPad + portsH + gapBeforeWidgets + widgetsTotalH + bottomPad
        val height = if (rawWidgets.isEmpty() && origHeight > 0f) {
            maxOf(naturalHeight, origHeight.coerceAtMost(160f))
        } else {
            naturalHeight
        }
        val title = (nodeObj?.get("_meta") as? JsonObject)?.text("title")
            ?: original?.text("title")
            ?: ComfyCatalogMeta.nodeTitle(type, definition)
        return GraphCard(id, type, title, inputs, outputs, placedWidgets, width, height, textScale)
    }

    private fun resolveInputs(
        doc: ComfyWorkflow,
        id: String,
        original: JsonObject?,
        definition: JsonObject?,
        spec: NodeSpec?,
    ): List<Socket> {
        val sockets = linkedMapOf<String, String>()
        spec?.sockets?.let(sockets::putAll)
        val groups = definition?.get("input") as? JsonObject
        for (group in listOf("required", "optional")) {
            for ((name, raw) in (groups?.get(group) as? JsonObject).orEmpty()) {
                val parts = raw as? JsonArray ?: continue
                val kind = (parts.firstOrNull() as? JsonPrimitive)?.content ?: continue
                val force = (parts.getOrNull(1) as? JsonObject)?.text("forceInput") == "true"
                if (force || (kind !in widgetTypes && '.' !in name)) sockets[name] = kind
            }
        }
        for (entry in (original?.get("inputs") as? JsonArray).orEmpty()) {
            val slot = entry as? JsonObject
            if (slot == null) {
                MineLog.w(TAG, "跳过非对象的 original.inputs 槽位（node=$id）")
                continue
            }
            slot.text("name")?.let {
                sockets[it] = slot.text("type")?.takeUnless { t -> t == "*" } ?: sockets[it] ?: "*"
            }
        }
        for ((name, value) in safeInputs(doc, id)) if (value.linkSource() != null) sockets.putIfAbsent(name, "*")
        return sockets.entries.mapIndexed { i, (name, kind) -> Socket(id, name, kind, i, false) }
    }

    private fun resolveOutputs(
        id: String,
        type: String,
        original: JsonObject?,
        definition: JsonObject?,
        spec: NodeSpec?,
    ): List<Socket> {
        val stored = (original?.get("outputs") as? JsonArray).orEmpty().mapNotNull { entry ->
            (entry as? JsonObject).also {
                if (it == null) MineLog.w(TAG, "跳过非对象的 original.outputs 槽位（node=$id）")
            }
        }
        val remote = (definition?.get("output") as? JsonArray).orEmpty()
        val names = (definition?.get("output_name") as? JsonArray).orEmpty()
        val count = maxOf(
            stored.size,
            remote.size,
            spec?.outputs?.size ?: 0,
            (usedOutputs[id]?.maxOfOrNull { it.slot } ?: -1) + 1,
        )
        return List(count) { i ->
            val saved = stored.getOrNull(i)
            val kind = saved?.text("type")?.takeUnless { it == "*" }
                ?: (remote.getOrNull(i) as? JsonPrimitive)?.content
                ?: spec?.outputs?.getOrNull(i) ?: "*"
            val name = saved?.text("label") ?: saved?.text("name")?.takeUnless { it == kind || it == "*" }
                ?: (names.getOrNull(i) as? JsonPrimitive)?.content?.takeUnless { it == kind }
                ?: if (type == "WanImageToVideo") listOf("positive", "negative", "latent").getOrNull(i) else null
            Socket(id, name?.takeIf { it.isNotBlank() } ?: kind, kind, i, true)
        }.let { list ->
            list.map { p -> if (list.count { it.name == p.name } > 1) p.copy(name = "${p.name} [${p.slot}]") else p }
        }
    }

    private fun buildWidgets(
        doc: ComfyWorkflow,
        id: String,
        type: String,
        definition: JsonObject?,
        spec: NodeSpec?,
    ): List<CardWidget> {
        val inputs = safeInputs(doc, id)
        val orderedKeys = buildList {
            spec?.widgetOrder?.filter { it != "-" && it in inputs }?.forEach { add(it) }
            for (k in inputs.keys) if (k !in this) add(k)
        }
        return orderedKeys.mapNotNull { name ->
            val value = inputs[name] as? JsonPrimitive ?: return@mapNotNull null
            val meta = ComfyCatalogMeta.fieldMetadata(definition, name)
            val kind = when {
                value.booleanOrNull != null -> WidgetKind.BOOLEAN
                ComfyCatalogMeta.isMultilineField(name, value, meta) -> WidgetKind.MULTILINE
                else -> WidgetKind.CAPSULE
            }
            val height = (if (kind == WidgetKind.MULTILINE) WidgetMultilineHeight else WidgetCapsuleHeight) * textScale
            CardWidget(
                name = name,
                label = ComfyCatalogMeta.fieldDisplayName(name),
                value = ComfyCatalogMeta.formatValue(value),
                kind = kind,
                exposedKey = exposedByField[ComfyField(id, name)],
                isRandomSeed = type == "KSampler" && name == "seed" && id in doc.randomSeeds,
                topOffset = 0f,
                height = height,
            )
        }
    }

    private fun placeWidgets(
        raw: List<CardWidget>,
        startY: Float,
        origHeight: Float,
        baseHeightWithoutMultilineExtra: Float,
    ): Pair<List<CardWidget>, Float> {
        if (raw.isEmpty()) return emptyList<CardWidget>() to 0f
        val gap = WidgetRowGap * textScale
        val rawSum = raw.sumOf { it.height.toDouble() }.toFloat() + (raw.size - 1) * gap
        val multilineIndex = raw.indexOfLast { it.kind == WidgetKind.MULTILINE }
        val extraForMultiline = if (multilineIndex >= 0 && origHeight > 0f) {
            (origHeight.coerceAtMost(240f) - (baseHeightWithoutMultilineExtra + rawSum)).coerceAtLeast(0f)
        } else 0f
        var y = startY
        val placed = raw.mapIndexed { idx, w ->
            val h = if (idx == multilineIndex) w.height + extraForMultiline else w.height
            val item = w.copy(topOffset = y, height = h)
            y += h + gap
            item
        }
        val total = (y - startY - gap).coerceAtLeast(0f)
        return placed to total
    }

    private fun dimension(original: JsonObject?, index: Int): Float {
        val size = original?.get("size")
        val value = (size as? JsonArray)?.getOrNull(index) ?: (size as? JsonObject)?.get(index.toString())
        return (value as? JsonPrimitive)?.floatOrNull ?: 0f
    }

    fun newCard(type: String, definitions: JsonObject): GraphCard {
        val doc = ComfyWorkflow().add(type, NodePoint(0f, 0f), ComfyCatalogMeta.defaultsFor(type, definitions))
        return ComfyGraphLayout(doc, definitions, textScale, measureLabel).cards.values.single()
    }

    fun hit(point: Offset, radius: Float, position: (String) -> Offset): Socket? {
        var nearest: Socket? = null
        var distance = radius * radius
        for (card in hitOrder) {
            val local = point - position(card.id)
            if (!(local.x >= -radius && local.x < card.width + radius &&
                    local.y >= -radius && local.y < card.height + radius)) continue
            card.forEachPort { p ->
                val d = (local - card.anchor(p)).getDistanceSquared()
                if (d < distance) {
                    nearest = p
                    distance = d
                }
            }
            if (nearest != null) return nearest
            if (Rect(0f, 0f, card.width, card.height).contains(local)) {
                card.forEachPort { p ->
                    val anchor = card.anchor(p)
                    val inward = (local.x - anchor.x) * if (p.output) -1f else 1f
                    val width = (labelWidths[p.name] ?: 0f) + 12f
                    if (inward in 0f..width && kotlin.math.abs(local.y - anchor.y) < card.rowHeight / 2) return p
                }
                break
            }
        }
        return nearest
    }

    companion object {
        private const val TAG = "ComfyGraphLayout"

        fun importDocument(source: String, definitions: JsonObject): ComfyWorkflow {
            val parsed = Json.parseToJsonElement(source)
            val raw = parsed as? JsonObject ?: throw IllegalArgumentException("请选择画布或 API 工作流 JSON")
            val doc = WorkflowImport.read(raw, definitions)
            if (doc.original != null || ("positions" in raw && raw["nodes"] is JsonObject)) return doc
            val cards = ComfyGraphLayout(doc, definitions).cards
            val positions = mutableMapOf<String, NodePoint>()
            var x = 0f
            for (column in doc.positions.entries.groupBy { it.value.x }.toSortedMap().values) {
                var y = 0f
                var maxWidth = 0f
                for ((id, _) in column.sortedBy { it.value.y }) {
                    val card = cards[id] ?: continue
                    positions[id] = NodePoint(x, y)
                    y += card.height + 48f
                    if (card.width > maxWidth) maxWidth = card.width
                }
                if (maxWidth > 0f) x += maxWidth + 80f
            }
            return doc.copy(positions = positions)
        }

        private const val MAX_OUTPUT_SLOT_INDEX = 1024
        private val widgetTypes = setOf("INT", "FLOAT", "STRING", "BOOLEAN", "COMBO", "DYNAMICCOMBO", "DYNAMIC_COMBO")
    }
}
