package com.mine.mio.core.comfy

import kotlinx.serialization.json.*

private const val MAX_SUBGRAPH_DEPTH = 16

/** Resolves UI-only nodes after applying the run's input overrides. */
internal fun ComfyWorkflow.executionNodes(
    activeSubgraphs: MutableSet<String> = mutableSetOf(),
    subgraphDepth: Int = 0,
): JsonObject {
    require(subgraphDepth <= MAX_SUBGRAPH_DEPTH) { "画布子图包含循环引用或嵌套过深" }
    val source = (original?.get("nodes") as? JsonArray).orEmpty()
        .mapNotNull { it as? JsonObject }
        .mapNotNull { n -> n.text("id")?.let { it to n } }
        .toMap()
    val subgraphs = ((original?.get("definitions") as? JsonObject)?.get("subgraphs") as? JsonArray).orEmpty()
        .mapNotNull { it as? JsonObject }
        .mapNotNull { g -> g.text("id")?.let { it to g } }
        .toMap()
    val inlined = mutableMapOf<String,JsonObject>()
    val returned = mutableMapOf<Pair<String,Int>,JsonElement?>()
    val processing = mutableSetOf<Pair<String,Int>>()
    fun mode(id: String) = source[id]?.text("mode")
    fun slotType(id: String, slot: Int): String? = (source[id]?.get("outputs") as? JsonArray)
        ?.getOrNull(slot)?.let { it as? JsonObject }?.text("type") ?: ComfyNodes.catalog[type(id)]?.outputs?.getOrNull(slot)
    fun resolve(v: JsonElement): JsonElement? {
        val id = v.linkSource() ?: return v
        if (id !in nodes) return v
        val slot = v.jsonArray[1].jsonPrimitive.int
        val key = id to slot
        if (key in returned) return returned[key]
        require(processing.add(key)) { "画布包含循环连接" }
        val out = when {
            mode(id) == "2" -> null
            mode(id) == "4" || type(id) == "Reroute" -> {
                val target = slotType(id,slot)
                val candidates = (source[id]?.get("inputs") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                val field = candidates.firstOrNull { it.text("type") == target && inputs(id)[it.text("name")] != null }
                    ?: candidates.singleOrNull()
                field?.text("name")?.let { inputs(id)[it] }?.let(::resolve)
            }
            type(id) == "PrimitiveNode" -> inputs(id)["value"]
            type(id) in subgraphs -> {
                val subType = type(id)
                val nextDepth = subgraphDepth + 1
                require(nextDepth <= MAX_SUBGRAPH_DEPTH && subType !in activeSubgraphs) {
                    "画布子图包含循环引用或嵌套过深"
                }
                val def = subgraphs.getValue(subType)
                val nested = WorkflowImport.read(def.with("definitions", original?.get("definitions") ?: JsonObject(emptyMap())).toString())
                require(nested.issues.isEmpty()) { "$id 的子图需要 API 导出：" + nested.issues.values.joinToString() }
                val names = (def["inputs"] as? JsonArray).orEmpty()
                    .mapNotNull { it as? JsonObject }
                    .map { requireNotNull(it.text("name")) { "子图 $id 输入缺少 name" } }
                val inId = (def["inputNode"] as? JsonObject)?.text("id")
                val outId = (def["outputNode"] as? JsonObject)?.text("id")
                fun expand(x: JsonElement): JsonElement? {
                    val upstream = x.linkSource() ?: return x
                    val index = x.jsonArray[1].jsonPrimitive.int
                    return if (upstream == inId) names.getOrNull(index)?.let { inputs(id)[it] }?.let(::resolve)
                        else connection("$id:$upstream",index)
                }
                activeSubgraphs.add(subType)
                val nestedExec = try {
                    nested.executionNodes(activeSubgraphs, nextDepth)
                } finally {
                    activeSubgraphs.remove(subType)
                }
                for ((child,body) in nestedExec) {
                    val n = body.jsonObject
                    inlined["$id:$child"] = n.with("inputs",buildJsonObject {
                        for ((k,value) in n.getValue("inputs").jsonObject) expand(value)?.let { put(k,it) }
                    })
                }
                val edge = (def["links"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.find {
                    it.text("target_id") == outId && it.text("target_slot") == slot.toString()
                }
                edge?.let {
                    val originId = requireNotNull(it.text("origin_id")) { "子图 $id 连线缺少 origin_id" }
                    val originSlot = requireNotNull((it["origin_slot"] as? JsonPrimitive)?.intOrNull) { "子图 $id 连线缺少 origin_slot" }
                    expand(connection(originId, originSlot))
                }
            }
            else -> v
        }
        processing.remove(key)
        returned[key] = out
        return out
    }
    return buildJsonObject {
        for ((id,body) in nodes) {
            if (mode(id) in setOf("2","4") || type(id) in setOf("Reroute","PrimitiveNode")) continue
            if (type(id) in subgraphs) {
                resolve(connection(id,0))
                continue
            }
            val values = buildJsonObject { for ((key,value) in inputs(id)) resolve(value)?.let { put(key,it) } }
            put(id,body.jsonObject.with("inputs",values))
        }
        inlined.forEach { (id,n) -> put(id,n) }
    }
}
