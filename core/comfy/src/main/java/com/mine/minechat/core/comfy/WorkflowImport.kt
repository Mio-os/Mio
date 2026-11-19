package com.mine.minechat.core.comfy

import kotlinx.serialization.json.*

object WorkflowImport {
    fun read(source: String, definitions: JsonObject = JsonObject(emptyMap())) =
        read(Json.parseToJsonElement(source).jsonObject, definitions)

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
        val local = (root["extra"] as? JsonObject)?.get("minechat") as? JsonObject
        val nodes = root.getValue("nodes").jsonArray.map { it.jsonObject }
        val groups = ((root["definitions"] as? JsonObject)?.get("subgraphs") as? JsonArray).orEmpty()
            .associate { it.jsonObject.text("id") to it.jsonObject }
        val issues = mutableMapOf<String, String>()
        val widgetNames = mutableMapOf<String,List<String>>()
        val positions = mutableMapOf<String, NodePoint>()
        val links = root["links"]?.jsonArray.orEmpty().associate { link ->
            if (link is JsonArray) link[0].jsonPrimitive.content to connection(link[1].jsonPrimitive.content, link[2].jsonPrimitive.int)
            else link.jsonObject.run { text("id")!! to connection(text("origin_id")!!, getValue("origin_slot").jsonPrimitive.int) }
        }
        val api = buildJsonObject {
            for (node in nodes) {
                val id = node.text("id")!!
                val type = node.text("type")!!
                val spec = ComfyNodes.catalog[type]
                val slots = (node["inputs"] as? JsonArray).orEmpty().map { it.jsonObject }
                val values = node["widgets_values"]
                val inputs = buildJsonObject {
                    when (values) {
                        is JsonObject -> values.forEach { (key, value) -> put(key, value) }
                        is JsonArray -> {
                            val proxy = ((node["properties"] as? JsonObject)?.get("proxyWidgets") as? JsonArray).orEmpty()
                            val savedNames = (local?.get("widgetNames") as? JsonObject)?.get(id) as? JsonArray
                            val names = when {
                                type == "PrimitiveNode" -> listOf("value","-")
                                type in groups -> proxy.map { it.jsonArray[1].jsonPrimitive.content }
                                type == "SaveAnimatedWEBP" -> listOf("filename_prefix","fps","lossless","quality","method","-")
                                spec != null -> spec.widgetOrder
                                definitions[type] is JsonObject -> instanceWidgets(definitions.getValue(type).jsonObject)
                                savedNames != null -> savedNames.map { it.jsonPrimitive.content }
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
                    for (slot in slots) slot.text("link")?.let { link -> links[link]?.let { put(slot.text("name")!!, it) } }
                }
                val pos = node["pos"]
                fun xy(i: Int) = when (pos) {
                    is JsonArray -> pos.getOrNull(i)
                    is JsonObject -> pos[i.toString()]
                    else -> null
                }?.jsonPrimitive?.floatOrNull ?: 0f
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
            val names = (order?.get(group) as? JsonArray)?.map { it.jsonPrimitive.content } ?: fields.keys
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
            (canvas.original?.get("nodes") as? JsonArray).orEmpty().any { it.jsonObject.text("id")==id && (it.jsonObject.text("mode") in setOf("2","4") || it.jsonObject.text("type") in setOf("Reroute","PrimitiveNode")) } }) { "API 导出缺少画布节点" }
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
