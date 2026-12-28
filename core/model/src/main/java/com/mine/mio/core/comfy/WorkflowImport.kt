package com.mine.mio.core.comfy

import kotlinx.serialization.json.*

object WorkflowImport {
    fun read(source: String, definitions: JsonObject = JsonObject(emptyMap())): ComfyWorkflow {
        val root = Json.parseToJsonElement(source) as? JsonObject
            ?: throw IllegalArgumentException("请选择画布或 API 工作流 JSON")
        return read(root, definitions)
    }

    fun read(root: JsonObject, definitions: JsonObject): ComfyWorkflow {
        if ("positions" in root && root["nodes"] is JsonObject) return Json.decodeFromJsonElement(root)
        if (root["nodes"] is JsonArray) return canvas(root, definitions)
        val api = (root["prompt"] as? JsonObject) ?: root
        require(api.isNotEmpty() && api.values.all { it is JsonObject && it.text("class_type") != null && it["inputs"] is JsonObject }) {
            "请选择画布或 API 工作流 JSON"
        }
        return ComfyWorkflow(api, layout(api), output = inferOutput(api))
    }

    private fun inferOutput(api: JsonObject) = api.keys.lastOrNull { api[it]?.jsonObject?.text("class_type") in setOf("SaveImage", "SaveVideo") }.orEmpty()

    private fun layout(api: JsonObject): Map<String, NodePoint> {
        val levels = mutableMapOf<String, Int>()
        val visiting = mutableSetOf<String>()
        fun level(id: String): Int {
            levels[id]?.let { return it }
            if (!visiting.add(id)) return 0
            val deps = api[id]?.jsonObject?.get("inputs")?.jsonObject?.values.orEmpty().mapNotNull { it.linkSource() }
            val depth = (deps.filter { it in api }.maxOfOrNull { level(it) } ?: -1) + 1
            visiting.remove(id)
            levels[id] = depth
            return depth
        }
        val rows = mutableMapOf<Int, Int>()
        return api.keys.associateWith { id ->
            val col = level(id)
            val row = rows.getOrDefault(col, 0)
            rows[col] = row + 1
            NodePoint(col * 225f, row * 115f)
        }
    }

    private fun canvas(root: JsonObject, definitions: JsonObject): ComfyWorkflow {
        val local = (root["extra"] as? JsonObject)?.get("mio") as? JsonObject
        val nodes = (root["nodes"] as? JsonArray).orEmpty().map {
            it as? JsonObject ?: throw IllegalArgumentException("画布节点必须是 JSON 对象")
        }
        val groups = ((root["definitions"] as? JsonObject)?.get("subgraphs") as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .mapNotNull { g -> g.text("id")?.let { it to g } }
            .toMap()
        val issues = mutableMapOf<String, String>()
        val widgetNames = mutableMapOf<String,List<String>>()
        val positions = mutableMapOf<String, NodePoint>()
        val links = (root["links"] as? JsonArray).orEmpty().mapNotNull { link ->
            when (link) {
                is JsonNull -> null
                is JsonArray -> {
                    val linkId = (link.getOrNull(0) as? JsonPrimitive)?.contentOrNull
                    val originId = (link.getOrNull(1) as? JsonPrimitive)?.contentOrNull
                    val originSlot = (link.getOrNull(2) as? JsonPrimitive)?.intOrNull
                    require(linkId != null && originId != null && originSlot != null) { "画布连线缺少必要字段" }
                    linkId to connection(originId, originSlot)
                }
                is JsonObject -> {
                    val linkId = link.text("id")
                    val originId = link.text("origin_id")
                    val originSlot = (link["origin_slot"] as? JsonPrimitive)?.intOrNull
                    require(linkId != null && originId != null && originSlot != null) { "画布连线缺少必要字段" }
                    linkId to connection(originId, originSlot)
                }
                else -> throw IllegalArgumentException("画布连线格式无效")
            }
        }.toMap()
        val api = buildJsonObject {
            for (node in nodes) {
                val id = requireNotNull(node.text("id")) { "画布节点缺少 id" }
                val type = requireNotNull(node.text("type")) { "画布节点 $id 缺少 type" }
                val spec = ComfyNodes.catalog[type]
                val slots = (node["inputs"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                val values = node["widgets_values"]
                val inputs = buildJsonObject {
                    when (values) {
                        is JsonObject -> values.forEach { (key, value) -> put(key, value) }
                        is JsonArray -> {
                            val proxy = ((node["properties"] as? JsonObject)?.get("proxyWidgets") as? JsonArray).orEmpty()
                            val savedNames = (local?.get("widgetNames") as? JsonObject)?.get(id) as? JsonArray
                            val names = when {
                                type == "PrimitiveNode" -> listOf("value","-")
                                type in groups -> proxy.mapNotNull { (it as? JsonArray)?.getOrNull(1)?.let { el -> (el as? JsonPrimitive)?.contentOrNull } }
                                type == "SaveAnimatedWEBP" -> listOf("filename_prefix","fps","lossless","quality","method","-")
                                spec != null -> spec.widgetOrder
                                definitions[type] is JsonObject -> instanceWidgets(definitions.getValue(type).jsonObject)
                                savedNames != null -> savedNames.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                                else -> slots.mapNotNull { (it["widget"] as? JsonObject)?.text("name") }
                            }
                            if (names.isNotEmpty()) widgetNames[id] = names
                            if (values.isNotEmpty() && (names.isEmpty() || values.size > names.size))
                                issues[id] = "$id · $type 的控件需要配对的 API 导出"
                            names.zip(values).filter { it.first != "-" }.forEach { (key, value) -> put(key, value) }
                        }
                        else -> Unit
                    }
                    ((local?.get("namedValues") as? JsonObject)?.get(id) as? JsonObject)?.let { saved ->
                        issues.remove(id)
                        saved.forEach { (name,value) -> put(name,value) }
                    }
                    for (slot in slots) slot.text("link")?.let { link ->
                        val slotName = slot.text("name") ?: return@let
                        links[link]?.let { put(slotName, it) }
                    }
                }
                val pos = node["pos"]
                fun xy(i: Int) = when (pos) {
                    is JsonArray -> pos.getOrNull(i)
                    is JsonObject -> pos[i.toString()]
                    else -> null
                }?.let { it as? JsonPrimitive }?.floatOrNull ?: 0f
                positions[id] = NodePoint(xy(0), xy(1))
                if (node.text("mode") in setOf("2","4")) issues.remove(id)
                put(id, buildJsonObject {
                    ((local?.get("extras") as? JsonObject)?.get(id) as? JsonObject)?.forEach { (k,v)->put(k,v) }
                    put("class_type", type); put("inputs", inputs)
                    node.text("title")?.let { put("_meta",((((local?.get("extras") as? JsonObject)?.get(id) as? JsonObject)?.get("_meta") as? JsonObject) ?: JsonObject(emptyMap())).with("title",JsonPrimitive(it))) }
                })
            }
        }
        return ComfyWorkflow(api, positions, local?.text("output") ?: inferOutput(api),
            local?.text("index")?.toIntOrNull() ?: 0,
            local?.get("parameters")?.let { Json.decodeFromJsonElement<List<ComfyParameter>>(it) }.orEmpty(), root, issues, widgetNames,
            local?.get("randomSeeds")?.let { Json.decodeFromJsonElement<Set<String>>(it) } ?: nodes.filter { it.text("type")=="KSampler" && (it["widgets_values"] as? JsonArray)?.getOrNull(1)==JsonPrimitive("randomize") }.mapNotNull { it.text("id") }.toSet())
    }

    private fun instanceWidgets(definition: JsonObject): List<String> = buildList {
        val groups = definition["input"] as? JsonObject ?: return@buildList
        val order = definition["input_order"] as? JsonObject
        for (group in listOf("required","optional")) {
            val fields = groups[group] as? JsonObject ?: continue
            val names = (order?.get(group) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: fields.keys
            for (field in names) {
                val parts = fields[field] as? JsonArray ?: continue
                val kind = parts.firstOrNull()
                val options = parts.getOrNull(1) as? JsonObject
                if ((kind is JsonArray || (kind as? JsonPrimitive)?.content in setOf("STRING","INT","FLOAT","BOOLEAN","COMBO")) &&
                    options?.text("forceInput") != "true") {
                    add(field)
                    if (options?.text("control_after_generate") == "true") add("-")
                }
            }
        }
    }

    fun pair(canvas: ComfyWorkflow, exported: String): ComfyWorkflow {
        val api = read(exported)
        require(api.original == null && api.issues.isEmpty())
        val shared = canvas.nodes.keys.intersect(api.nodes.keys)
        require(shared.isNotEmpty() && shared.all { canvas.type(it) == api.type(it) }) { "这两份文件的节点不匹配" }
        require(canvas.nodes.keys.all { id -> id in shared || id in canvas.issues || api.nodes.keys.any { it.startsWith("$id:") } ||
            (canvas.original?.get("nodes") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.any { it.text("id")==id && (it.text("mode") in setOf("2","4") || it.text("type") in setOf("Reroute","PrimitiveNode")) } }) { "API 导出缺少画布节点" }
        for (id in shared) {
            for ((name,value) in canvas.inputs(id)) {
                if (value.linkSource() in shared) require(api.inputs(id)[name] == value) { "$id · $name 与 API 连线不匹配" }
            }
        }
        return api.copy(widgetNames=canvas.widgetNames.filterKeys { it !in canvas.issues },randomSeeds=canvas.randomSeeds,
            resultIndex=canvas.resultIndex,original = canvas.original, positions = api.positions + canvas.positions,
            parameters = canvas.parameters, output = canvas.output.takeIf { it in api.nodes } ?: api.output)
    }
}
