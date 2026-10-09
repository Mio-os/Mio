package com.mine.minechat.core.domain.variable

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * 变量文档的 JSON 路径原语（写时复制）。
 *
 * ## 为什么是「写时复制」而不是可变 AST
 * 变量值用 kotlinx 的 `JsonElement` 表示（与全仓一致、零新依赖），它是**不可变**的 ⇒ 每次写入要沿路径
 * **重建**父链（`JsonObject(LinkedHashMap(root).apply { … })`）。这与 lodash 的就地改写观感不同、
 * 净效果等价：本功能的文档规模是「一层状态栏」，重建代价远小于一次 IO，且换来两个好处 ——
 * ① 天然无别名污染（MVU 里 `klona` 就是在防这个）；② 引擎整体是纯函数，[VariableEngine] 可直接单测。
 *
 * ## 数组下标口径
 * 段是字符串（[LodashPath] 产物）。落在**数组**上时只有**能解析成整数且在界内**的段才算下标；
 * 其余一律 `null`（= 该路径不存在）—— 这一条是**有意**与 JS 不同：JS 里 `arr['x'] = 1` 是给数组对象
 * 挂一个属性，`JSON.stringify` 时**会被丢掉**；本端直接判为不存在，比「写了却序列化不出来」诚实。
 */
internal object JsonPath {

    /** lodash `_.get`：任一段不存在即 `null`（不存在与值为 `null` 在调用方用 [contains] 区分）。 */
    fun get(root: JsonElement, segments: List<String>): JsonElement? {
        var current: JsonElement = root
        for (segment in segments) {
            current = when (val node = current) {
                is JsonObject -> node[segment] ?: return null
                is JsonArray -> node.elementAtOrNull(segment.toIntOrNull() ?: return null) ?: return null
                else -> return null
            }
        }
        return current
    }

    /** lodash `_.has`：整条路径**每一段**都存在（末值为 `null` 也算存在）。 */
    fun contains(root: JsonElement, segments: List<String>): Boolean {
        var current: JsonElement = root
        for (segment in segments) {
            current = when (val node = current) {
                is JsonObject -> node[segment] ?: return false
                is JsonArray -> node.elementAtOrNull(segment.toIntOrNull() ?: return false) ?: return false
                else -> return false
            }
        }
        return true
    }

    /**
     * 严格写入：**整条路径必须已存在**（等价「先 `_.has` 再写」的合并版）。
     * 任一段缺失或落在标量上 ⇒ 返回 `null`（调用方据此记 `ParseError`）。
     */
    fun putStrict(root: JsonElement, segments: List<String>, value: JsonElement): JsonElement? =
        put(root, segments, value, creating = false)

    /**
     * 宽松写入（lodash `_.set` 原语义）：中间缺失的段**自动造出来** —— 下一段是数字则造数组，否则造对象。
     */
    fun putCreating(root: JsonElement, segments: List<String>, value: JsonElement): JsonElement? =
        put(root, segments, value, creating = true)

    private fun put(
        root: JsonElement,
        segments: List<String>,
        value: JsonElement,
        creating: Boolean,
    ): JsonElement? {
        if (segments.isEmpty()) return value
        val head = segments.first()
        val rest = segments.drop(1)

        return when (root) {
            is JsonObject -> {
                val child = root[head]
                val newChild = when {
                    rest.isEmpty() -> value
                    child != null -> put(child, rest, value, creating) ?: return null
                    creating -> put(emptyContainerFor(rest.first()), rest, value, creating) ?: return null
                    else -> return null
                }
                JsonObject(LinkedHashMap(root).apply { this[head] = newChild })
            }

            is JsonArray -> {
                val index = head.toIntOrNull() ?: return null
                if (index < 0 || index >= root.size) return null
                val newChild = if (rest.isEmpty()) {
                    value
                } else {
                    put(root[index], rest, value, creating) ?: return null
                }
                JsonArray(root.toMutableList().apply { this[index] = newChild })
            }

            else -> return null
        }
    }

    /** 造中间容器：下一段是数字就当数组（lodash 同款启发式），否则当对象。 */
    private fun emptyContainerFor(nextSegment: String): JsonElement =
        if (nextSegment.toIntOrNull() != null) JsonArray(emptyList()) else JsonObject(emptyMap())

    /**
     * 删除节点（等价 lodash `_.unset`）：数组段按下标收缩长度、对象段删键。
     * **返回 `null` 表示路径不存在**（调用方据此记 `removePathUndefined`，而不是静默成功）。
     */
    fun remove(root: JsonElement, segments: List<String>): JsonElement? {
        if (segments.isEmpty()) return null
        val head = segments.first()
        val rest = segments.drop(1)

        return when (root) {
            is JsonObject -> {
                if (!root.containsKey(head)) return null
                if (rest.isEmpty()) {
                    JsonObject(LinkedHashMap(root).apply { remove(head) })
                } else {
                    val newChild = remove(root.getValue(head), rest) ?: return null
                    JsonObject(LinkedHashMap(root).apply { this[head] = newChild })
                }
            }

            is JsonArray -> {
                val index = head.toIntOrNull() ?: return null
                if (index < 0 || index >= root.size) return null
                if (rest.isEmpty()) {
                    JsonArray(root.toMutableList().apply { removeAt(index) })
                } else {
                    val newChild = remove(root[index], rest) ?: return null
                    JsonArray(root.toMutableList().apply { this[index] = newChild })
                }
            }

            else -> return null
        }
    }
}