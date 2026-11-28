package com.mine.mio.core.comfy

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable data class NodePoint(val x: Float, val y: Float)
@Serializable data class ComfyField(val node: String, val input: String)
@Serializable data class ComfyParameter(val key: String, val type: String, val targets: List<ComfyField>,
    val required: Boolean = true, val default: JsonElement? = null, val description: String = "", val choices: List<String> = emptyList()) {
    fun parse(raw: String): JsonPrimitive = when (type) {
        "integer" -> JsonPrimitive(raw.toLong())
        "number" -> JsonPrimitive(raw.toDouble().also { require(it.isFinite()) })
        "boolean" -> JsonPrimitive(raw.toBooleanStrict())
        else -> JsonPrimitive(raw)
    }
}

@Serializable data class ComfyWorkflow(
    val nodes: JsonObject = JsonObject(emptyMap()), val positions: Map<String, NodePoint> = emptyMap(),
    val output: String = "", val resultIndex: Int = 0, val parameters: List<ComfyParameter> = emptyList(),
    val original: JsonObject? = null, val issues: Map<String, String> = emptyMap(),
    val widgetNames: Map<String,List<String>> = emptyMap(), val randomSeeds: Set<String> = emptySet()
) {
    fun node(id: String) = nodes.getValue(id).jsonObject
    fun inputs(id: String) = node(id).getValue("inputs").jsonObject
    fun type(id: String) = node(id).text("class_type").orEmpty()
    fun setInput(id: String, name: String, value: JsonElement): ComfyWorkflow =
        copy(nodes = nodes.with(id, node(id).with("inputs", inputs(id).with(name, value))))

    fun add(type: String, point: NodePoint, defaults: JsonObject? = null): ComfyWorkflow {
        val initialInputs = defaults ?: ComfyNodes.catalog.getValue(type).defaults
        val reserved = (original?.get("nodes") as? JsonArray).orEmpty().mapNotNull { it.jsonObject.text("id") } +
            parameters.flatMap { it.targets }.map { it.node } + nodes.keys
        val id = generateSequence((reserved.mapNotNull(String::toIntOrNull).maxOrNull() ?: 0) + 1) { it + 1 }
            .first { it.toString() !in nodes }.toString()
        return copy(nodes = nodes.with(id, buildJsonObject { put("class_type", type); put("inputs", initialInputs) }),
            positions = positions + (id to point))
    }

    fun connect(source: String, slot: Int, target: String, field: String): ComfyWorkflow {
        require(source != target && source in nodes && target in nodes)
        val from = ComfyNodes.catalog[type(source)]?.outputs?.getOrNull(slot)
        val to = ComfyNodes.catalog[type(target)]?.sockets?.get(field)
        require(from == null || to == null || from == to) { "端口类型不匹配" }
        fun depends(id: String, seen: MutableSet<String>): Boolean = id == target ||
            (seen.add(id) && inputs(id).values.mapNotNull { it.linkSource() }.any { it in nodes && depends(it, seen) })
        require(!depends(source, mutableSetOf())) { "不能形成循环" }
        return setInput(target, field, connection(source, slot))
    }

    fun remove(id: String): ComfyWorkflow {
        val remaining = (nodes - id).mapValues { (_, value) ->
            val n = value.jsonObject
            n.with("inputs", JsonObject(n.getValue("inputs").jsonObject.filterValues { it.linkSource() != id }))
        }
        return copy(nodes = JsonObject(remaining), positions = positions - id, issues = issues - id, widgetNames = widgetNames-id, randomSeeds = randomSeeds-id,
            output = output.takeUnless { it == id }.orEmpty())
    }

    fun forSubmission(): ComfyWorkflow = randomSeeds.fold(this) { graph,id ->
        if (id in nodes && type(id) == "KSampler") graph.setInput(id,"seed",JsonPrimitive(kotlin.random.Random.nextLong(0, 1L shl 52)))
        else graph
    }.copy(randomSeeds=emptySet())

    fun exportApi(): JsonObject {
        require(issues.isEmpty()) { issues.values.joinToString() }
        return executionNodes()
    }

    fun mapped(target: ComfyField): Boolean = target.node in nodes && target.input in inputs(target.node) &&
        inputs(target.node)[target.input] !is JsonArray

    fun compile(arguments: JsonObject): JsonObject {
        require(issues.isEmpty()) { issues.values.joinToString() }
        require(output in nodes && resultIndex >= 0) { "请选择最终输出节点" }
        require(arguments.keys.all { k -> parameters.any { it.key == k } }) { "模板参数不存在" }
        var doc = this
        for (p in parameters) {
            require(p.targets.isNotEmpty() && p.targets.all(::mapped)) { "参数映射失效："+p.key }
            val value = arguments[p.key] ?: p.default
            require(!p.required || value != null) { "缺少参数 ${p.key}" }
            if (value == null) continue
            val scalar = value as? JsonPrimitive ?: error("参数类型不正确：${p.key}")
            require(when (p.type) {
                "integer" -> !scalar.isString && scalar.longOrNull != null
                "number" -> !scalar.isString && scalar.doubleOrNull?.isFinite() == true
                "boolean" -> !scalar.isString && scalar.booleanOrNull != null
                else -> scalar.isString && (p.choices.isEmpty() || scalar.content in p.choices)
            }) { "参数类型不正确：${p.key}" }
            for ((id, field) in p.targets) {
                doc = doc.setInput(id, field, scalar)
            }
        }
        return doc.executionNodes()
    }

    fun formArguments(prompt: String, fields: Map<String,String>) = buildJsonObject {
        for (p in parameters) {
            val raw = if (p.key == "prompt" && p.type == "string") prompt else fields[p.key]
            if (raw != null && (raw.isNotBlank() || (p.type == "string" && !p.required))) put(p.key,p.parse(raw))
        }
    }

    fun schema() = buildJsonObject {
        put("type", "object"); put("additionalProperties", false)
        putJsonObject("properties") { for (p in parameters) putJsonObject(p.key) {
            put("type", if (p.type == "image") "string" else p.type)
            put("description", if (p.type == "image") listOf(p.description,"图库引用或本轮图片附件 attachment:1（从 1 开始）").filter(String::isNotBlank).joinToString(" · ") else p.description.ifBlank { p.key })
            if (p.choices.isNotEmpty()) putJsonArray("enum") { p.choices.forEach { add(it) } }
            p.default?.let { put("default", it) }
        } }
        putJsonArray("required") { parameters.filter { it.required && it.default == null }.forEach { add(it.key) } }
    }
}

fun JsonElement.linkSource(): String? = (this as? JsonArray)?.takeIf { it.size == 2 && (it[1] as? JsonPrimitive)?.intOrNull != null }
    ?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }

/** Request-local tool metadata. Credentials stay in the settings repository. */
@Serializable data class ComfyOffer(val profileId: String,val baseUrl: String,val graph: ComfyWorkflow)
