package com.mine.mio.core.comfyeditor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.mine.mio.core.comfy.*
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
    private val originals = (doc.original?.get("nodes") as? JsonArray).orEmpty()
        .map { it.jsonObject }.associateBy { it.text("id") }
    private val links = doc.nodes.keys.flatMap { id ->
        doc.inputs(id).mapNotNull { (field, value) ->
            val src = value.linkSource() ?: return@mapNotNull null
            Link(src, value.jsonArray[1].jsonPrimitive.int, id, field)
        }
    }

    private data class Link(val src: String, val slot: Int, val dst: String, val field: String)

    private val usedOutputs = links.groupBy { it.src }
    private val exposedByField: Map<ComfyField, String> = buildMap {
        for (p in doc.parameters) for (t in p.targets) put(t, p.key)
    }

    val cards = doc.nodes.keys.associateWith { id -> buildCard(doc, definitions, id) }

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

    private fun buildCard(doc: ComfyWorkflow, definitions: JsonObject, id: String): GraphCard {
        val type = doc.type(id)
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
        val title = (doc.node(id)["_meta"] as? JsonObject)?.text("title")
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
            val slot = entry.jsonObject
            slot.text("name")?.let {
                sockets[it] = slot.text("type")?.takeUnless { t -> t == "*" } ?: sockets[it] ?: "*"
            }
        }
        for ((name, value) in doc.inputs(id)) if (value.linkSource() != null) sockets.putIfAbsent(name, "*")
        return sockets.entries.mapIndexed { i, (name, kind) -> Socket(id, name, kind, i, false) }
    }

    private fun resolveOutputs(
        id: String,
        type: String,
        original: JsonObject?,
        definition: JsonObject?,
        spec: NodeSpec?,
    ): List<Socket> {
        val stored = (original?.get("outputs") as? JsonArray).orEmpty().map { it.jsonObject }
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
        val inputs = doc.inputs(id)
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
                    val width = labelWidths.getValue(p.name) + 12f
                    if (inward in 0f..width && kotlin.math.abs(local.y - anchor.y) < card.rowHeight / 2) return p
                }
                break
            }
        }
        return nearest
    }

    companion object {
        fun importDocument(source: String, definitions: JsonObject): ComfyWorkflow {
            val raw = Json.parseToJsonElement(source).jsonObject
            val doc = WorkflowImport.read(raw, definitions)
            if (doc.original != null || ("positions" in raw && raw["nodes"] is JsonObject)) return doc
            val cards = ComfyGraphLayout(doc, definitions).cards
            val positions = mutableMapOf<String, NodePoint>()
            var x = 0f
            for (column in doc.positions.entries.groupBy { it.value.x }.toSortedMap().values) {
                var y = 0f
                for ((id, _) in column.sortedBy { it.value.y }) {
                    positions[id] = NodePoint(x, y)
                    y += cards.getValue(id).height + 48f
                }
                x += column.maxOf { cards.getValue(it.key).width } + 80f
            }
            return doc.copy(positions = positions)
        }

        private val widgetTypes = setOf("INT", "FLOAT", "STRING", "BOOLEAN", "COMBO", "DYNAMICCOMBO", "DYNAMIC_COMBO")
    }
}
