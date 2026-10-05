package com.mine.minechat.core.domain.prompt.card

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.ByteBuffer
import java.util.zip.Inflater

/**
 * SillyTavern 角色卡解析（纯 JVM，core:domain 内），**忠实 st_pipeline/loader.py**（阶段 G）：
 *  - PNG：签名校验 → 扫描 tEXt（latin-1）/ zTXt（zlib 解压，utf-8）/ iTXt（压缩标志 0x01，utf-8），
 *    IEND 截止；关键字 **ccv3 优先、其次 chara**（对照 `_extract_png`）；块内容**宽容双路解码**
 *    （先 base64→UTF-8→JSON，失败再按原文 JSON，对照 `_try_decode`——兼容两种存法）；
 *  - JSON 文件：剥 BOM（`﻿`）后直接解析，顶层必须是对象；
 *  - V1 裸卡（无 `data` 对象）走 [normalizeV2]（to_v3 等价子集）：仅基础六项进 data、
 *    extensions 全新重建 → **根级 character_book / extensions.regex_scripts 随归一丢弃**（忠实边界）；
 *    `data` 存在但非对象（如 null）也归一（loader.py 会带病透传至下游崩溃，此处更健壮，文档化偏差）。
 * 内嵌资产提取见 [CharacterCardAssetMapper]（worldinfo.norm_card_entry / regex_engine.norm 对齐）。
 * CharX / BYAF / YAML 容器不在客户端范围（方案.md §7 阶段 G 收缩决议）。
 */
object CharacterCardJsonParser {

    private val BOM = 0xFEFF.toChar()

    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** 解析任意来源（按文件名后缀分流）的角色卡；失败抛 [IllegalArgumentException]。 */
    fun parse(fileName: String, rawBytes: ByteArray): ParsedCharacterCard {
        val root = if (fileName.endsWith(".png", ignoreCase = true)) {
            parsePng(rawBytes)
        } else {
            parseJsonText(rawBytes.decodeToString().removePrefix(BOM.toString()))
        }
        val normalized = normalizeV2(root)
        val data = normalized["data"] as? JsonObject ?: JsonObject(emptyMap())
        val fields = mapFields(normalized, fileName.substringBeforeLast('.'))
        return ParsedCharacterCard(
            fields = fields,
            book = CharacterCardAssetMapper.bookOf(data, fields.name),
            regexScripts = CharacterCardAssetMapper.scriptsOf(data),
        )
    }

    // ── PNG 容器（对照 loader.py _read_png_text_chunks / _extract_png / _try_decode） ──

    private fun parsePng(rawBytes: ByteArray): JsonObject {
        val chunks = readPngTextChunks(rawBytes)
        if (chunks.isEmpty()) throw IllegalArgumentException("PNG 中没有任何 tEXt/zTXt/iTXt 块")
        // ST read(): ccv3 优先，其次 chara；同关键字按块出现顺序，第一个解码成功者胜出
        for (kw in listOf("ccv3", "chara")) {
            for ((k, v) in chunks) {
                if (k.equals(kw, ignoreCase = true)) tryDecode(v)?.let { return it }
            }
        }
        val found = chunks.map { it.first }.distinct().sorted().joinToString(", ")
        throw IllegalArgumentException("PNG 无可用 ccv3/chara 块。块: $found")
    }

    /** 扫描全部文本块（关键字 → 文本）；坏块静默跳过（对照 loader 的 try/pass），截断文件抛错。 */
    private fun readPngTextChunks(raw: ByteArray): List<Pair<String, String>> {
        if (raw.size < 8 || !raw.sliceArray(0 until 8).contentEquals(PNG_SIGNATURE)) {
            throw IllegalArgumentException("不是合法的 PNG 文件（头部签名不匹配）")
        }
        val out = mutableListOf<Pair<String, String>>()
        var idx = 8L
        while (idx + 8 <= raw.size) {
            val length = ((raw[idx.toInt()].toLong() and 0xFF) shl 24) or
                ((raw[idx.toInt() + 1].toLong() and 0xFF) shl 16) or
                ((raw[idx.toInt() + 2].toLong() and 0xFF) shl 8) or
                (raw[idx.toInt() + 3].toLong() and 0xFF)
            val ctype = String(raw, idx.toInt() + 4, 4, Charsets.US_ASCII)
            idx += 8
            if (idx + length + 4 > raw.size) {
                throw IllegalArgumentException("PNG chunk 数据不完整（文件可能被截断）")
            }
            val cdata = raw.sliceArray(idx.toInt() until (idx + length).toInt())
            idx += length + 4
            if (ctype == "IEND") break
            when (ctype) {
                // tEXt: keyword \x00 text，均 latin-1（base64 是 ASCII，原文 JSON 的非 ASCII 由解码候选兜底）
                "tEXt" -> {
                    val z = cdata.indexOf(0)
                    if (z >= 0) out += String(cdata, 0, z, Charsets.ISO_8859_1) to
                        String(cdata, z + 1, cdata.size - z - 1, Charsets.ISO_8859_1)
                }
                // zTXt: keyword \x00 method \x00? 实为 keyword \x00 method(=0) deflate 流；≥2 个 NUL 才有效
                "zTXt" -> if (cdata.count { it == 0.toByte() } >= 2) {
                    val z = cdata.indexOf(0)
                    val rest = cdata.sliceArray((z + 1) until cdata.size)
                    if (rest.isNotEmpty()) runCatching {
                        String(inflater(rest, 1), Charsets.UTF_8)
                    }.onSuccess { out += String(cdata, 0, z, Charsets.ISO_8859_1) to it }
                }
                // iTXt: kw \x00 flag \x00 method \x00 lang \x00 translatedKw \x00 text；flag=1 → zlib 压缩
                "iTXt" -> if (cdata.count { it == 0.toByte() } >= 5) {
                    val parts = splitZeros(cdata, 5)
                    if (parts.size == 6) runCatching {
                        val body = if (parts[1].contentEquals(byteArrayOf(1))) inflater(parts[5], 0) else parts[5]
                        String(body, Charsets.UTF_8)
                    }.onSuccess { out += String(parts[0], Charsets.ISO_8859_1) to it }
                }
            }
        }
        return out
    }

    /** zlib 解压（跳过 [skip] 字节头，如 zTXt 的压缩方法字节）。 */
    private fun inflater(data: ByteArray, skip: Int): ByteArray {
        val inf = Inflater()
        inf.setInput(data, skip, data.size - skip)
        val buf = java.io.ByteArrayOutputStream()
        val tmp = ByteArray(4096)
        while (!inf.finished()) {
            val count = inf.inflate(tmp)
            if (count == 0 && inf.needsInput()) {
                // 流被截断：对照 Python zlib.decompress 抛错 → 由调用方 runCatching 跳过该块
                inf.end()
                throw java.util.zip.DataFormatException("zlib 流不完整")
            }
            buf.write(tmp, 0, count)
        }
        inf.end()
        return buf.toByteArray()
    }

    /** 按前 [limit] 个 NUL 切成 limit+1 段（不足则段数更少，对照 Python split(b'\x00', n)）。 */
    private fun splitZeros(data: ByteArray, limit: Int): List<ByteArray> {
        val parts = mutableListOf<ByteArray>()
        var start = 0
        var n = 0
        for (i in data.indices) {
            if (data[i] == 0.toByte() && n < limit) {
                parts += data.sliceArray(start until i)
                start = i + 1
                n++
            }
        }
        parts += data.sliceArray(start until data.size)
        return parts
    }

    /** 宽容双路解码（对照 _try_decode）：① base64→严格 UTF-8→JSON 对象；② 原文→JSON 对象。 */
    private fun tryDecode(text: String): JsonObject? {
        runCatching {
            // MIME 解码器忽略非字母表字符 ≈ Python b64decode(validate=False)
            val decoded = java.util.Base64.getMimeDecoder().decode(text)
            // 严格 UTF-8（REPORT）：非法字节序列 → 候选作废，落到原文路（对照 UnicodeDecodeError 分支）
            val s = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(decoded)).toString()
            asCardObject(s)?.let { return it }
        }
        return asCardObject(text)
    }

    private fun asCardObject(s: String): JsonObject? =
        runCatching { Json.parseToJsonElement(s) }.getOrNull() as? JsonObject

    private fun parseJsonText(text: String): JsonObject =
        Json.parseToJsonElement(text) as? JsonObject
            ?: throw IllegalArgumentException("角色卡 JSON 顶层不是对象")

    // ── V1 → V3 归一（对照 loader.py to_v3 的等价子集：只建映射要消费的节点） ──

    /**
     * `data` 已是对象 → 原样透传（V2/V3）；否则重建（V1 裸卡）：
     * data 仅收基础六项（`card.get(k) or ''` truthy 塌缩），extensions 全新
     * → 根级 character_book / regex_scripts 不进 data，内嵌资产随之丢弃（忠实边界）；
     * 根级 name/tags/creator 保留（to_v3 输出根同构，供 [mapFields] 回落）。
     */
    internal fun normalizeV2(root: JsonObject): JsonObject {
        if (root["data"] is JsonObject) return root
        val keys = listOf("name", "description", "personality", "scenario", "first_mes", "mes_example")
        val data = JsonObject(keys.associateWith {
            JsonPrimitive(CharacterCardAssetMapper.truthyString(root[it]))
        })
        return JsonObject(buildMap {
            put("name", JsonPrimitive(CharacterCardAssetMapper.truthyString(root["name"])))
            put("creator", JsonPrimitive(CharacterCardAssetMapper.truthyString(root["creator"])))
            put("tags", root["tags"]?.takeIf { CharacterCardAssetMapper.truthy(it) } ?: JsonArray(emptyList()))
            put("data", data)
        })
    }

    // ── 字段映射（data 优先；name/tags/creator/source 根回落 = V1 归一后仍可从根取） ──

    internal fun mapFields(root: JsonObject, fallbackName: String): CharacterCardFields {
        val data = root["data"] as? JsonObject ?: JsonObject(emptyMap())
        val name = data.str("name").ifBlank { root.str("name") }.ifBlank { fallbackName }
        return CharacterCardFields(
            name = name,
            description = data.str("description"),
            personality = data.str("personality"),
            scenario = data.str("scenario"),
            firstMessage = data.str("first_mes"),
            mesExamples = data.str("mes_example"),
            systemPrompt = data.str("system_prompt"),
            postHistoryInstructions = data.str("post_history_instructions"),
            creatorNotes = data.str("creator_notes"),
            alternateGreetings = data.strList("alternate_greetings"),
            groupOnlyGreetings = data.strList("group_only_greetings"),
            nickname = data.str("nickname"),
            tags = data.strList("tags").ifEmpty { root.strList("tags") },
            creator = data.str("creator").ifBlank { root.str("creator") },
            characterVersion = data.str("character_version"),
            source = data.str("source").ifBlank { root.str("source") },
        )
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

    private fun JsonObject.strList(key: String): List<String> =
        ((this[key] as? JsonArray) ?: return emptyList()).mapNotNull { el ->
            (el as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
        }
}
