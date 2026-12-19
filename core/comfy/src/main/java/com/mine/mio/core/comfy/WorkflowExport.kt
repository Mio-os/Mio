package com.mine.mio.core.comfy

import kotlinx.serialization.json.*

/** Writes standard canvas node/slot/link records; unknown node properties stay on their original record. */
fun ComfyWorkflow.canvasJson(): JsonObject {
    val source = original ?: JsonObject(emptyMap())
    val old = (source["nodes"] as? JsonArray).orEmpty()
        .mapNotNull { it as? JsonObject }
        .mapNotNull { n -> n.text("id")?.let { it to n } }
        .toMap()
    val version1 = source.text("version")?.toDoubleOrNull()?.let { it >= 1 } == true
    val links = mutableListOf<JsonElement>()
    val outLinks = mutableMapOf<Pair<String,Int>,MutableList<Int>>()
    fun idValue(id: String) = id.toIntOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(id)
    val records = nodes.keys.associateWith { id ->
        val node = node(id)
        val src = old[id] ?: JsonObject(emptyMap())
        val spec = ComfyNodes.catalog[type(id)]
        val oldSlots = (src["inputs"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.associateBy { it.text("name") }
        val fields = (oldSlots.keys.filterNotNull()+spec?.sockets.orEmpty().keys+inputs(id).filterValues { it.linkSource()!=null }.keys).distinct()
        val ports = fields.mapIndexed { index,name ->
            val prev = oldSlots[name] ?: JsonObject(emptyMap())
            val kind = prev.text("type") ?: spec?.sockets?.get(name) ?: "*"
            val link = inputs(id)[name] as? JsonArray
            val origin = link?.linkSource()
            val num = if (origin != null) {
                val number = links.size+1
                val slot = link[1].jsonPrimitive.int
                outLinks.getOrPut(origin to slot) { mutableListOf() }.add(number)
                links += if (version1) buildJsonObject {
                    put("id",number);put("origin_id",idValue(origin));put("origin_slot",slot)
                    put("target_id",idValue(id));put("target_slot",index);put("type",kind)
                } else buildJsonArray { add(number);add(idValue(origin));add(slot);add(idValue(id));add(index);add(kind) }
                JsonPrimitive(number)
            } else JsonNull
            prev.with("name",JsonPrimitive(name)).with("type",JsonPrimitive(kind)).with("link",num)
        }
        val pos = positions[id] ?: NodePoint(0f,0f)
        val previous = src["widgets_values"]
        val widgets = when {
            previous is JsonObject -> JsonObject(previous + inputs(id).filterValues { it.linkSource()==null })
            spec != null || id in widgetNames -> {
                val order = spec?.widgetOrder ?: widgetNames.getValue(id)
                val values = (previous as? JsonArray).orEmpty()
                val last = maxOf(values.size-1,order.indexOfLast { it in inputs(id) })
                JsonArray((0..last).map { i ->
                    val name = order.getOrNull(i)
                    inputs(id)[name]?.takeUnless { it.linkSource()!=null } ?: values.getOrNull(i)
                        ?: if (type(id)=="KSampler" && name=="-") JsonPrimitive("fixed") else JsonNull
                })
            }
            previous != null -> previous
            else -> JsonObject(inputs(id).filterValues { it.linkSource()==null })
        }
        buildJsonObject {
            put("size",buildJsonArray {add(280);add(150)});put("flags",JsonObject(emptyMap()));put("mode",0);put("order",0)
            put("properties",JsonObject(emptyMap()));src.forEach { (k,v)->put(k,v) }
            put("id",idValue(id));put("type",type(id));put("pos",buildJsonArray {add(pos.x);add(pos.y)})
            put("inputs",JsonArray(ports));put("widgets_values",widgets)
            (node["_meta"] as? JsonObject)?.text("title")?.let { put("title",it) }
        }
    }
    val lastNode = nodes.keys.mapNotNull(String::toIntOrNull).maxOrNull() ?: 0
    return buildJsonObject {
        source.forEach { (k,v)->put(k,v) };put("version",source["version"] ?: JsonPrimitive(0.4))
        put("groups",source["groups"] ?: JsonArray(emptyList()));put("links",JsonArray(links))
        if (version1) put("state",(source["state"] as? JsonObject ?: JsonObject(emptyMap()))
            .with("lastNodeId",JsonPrimitive(lastNode)).with("lastLinkId",JsonPrimitive(links.size)))
        else { put("last_node_id",lastNode);put("last_link_id",links.size) }
        putJsonArray("nodes") { for ((id,n) in records) {
            val prev = (old[id]?.get("outputs") as? JsonArray).orEmpty()
            val types = ComfyNodes.catalog[type(id)]?.outputs.orEmpty()
            val count = maxOf(prev.size,types.size,(outLinks.keys.filter { it.first==id }.maxOfOrNull { it.second } ?: -1)+1)
            add(n.with("outputs",buildJsonArray { repeat(count) { i ->
                val saved = prev.getOrNull(i) as? JsonObject
                val kind = types.getOrNull(i) ?: saved?.text("type") ?: "*"
                val ids = outLinks[id to i].orEmpty()
                add((saved ?: buildJsonObject {put("name",kind);put("type",kind)}).with("links",JsonArray(ids.map(::JsonPrimitive))))
            } }))
        } }
        put("extra",(source["extra"] as? JsonObject ?: JsonObject(emptyMap())).with("mio",buildJsonObject {
            put("widgetNames",Json.encodeToJsonElement(widgetNames.filterKeys { it in nodes }))
            put("extras",buildJsonObject { for (id in nodes.keys) {
                val other = node(id) - "class_type" - "inputs"
                if (other.isNotEmpty()) put(id,JsonObject(other))
            } })
            put("namedValues",buildJsonObject { for (id in nodes.keys) {
                if (id !in issues && type(id) !in ComfyNodes.catalog && id !in widgetNames && old[id]?.get("widgets_values") is JsonArray)
                    put(id,JsonObject(inputs(id).filterValues { it.linkSource() == null }))
            } })
            put("randomSeeds",Json.encodeToJsonElement(randomSeeds));put("output",output);put("index",resultIndex);put("parameters",Json.encodeToJsonElement(parameters))
        }))
    }
}
