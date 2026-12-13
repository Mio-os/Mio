package com.mine.mio.core.pets.pack

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import java.io.File

const val MioPetSchema = "mio-pet-v1"
const val BuiltInPackPath = "builtin:mio_blob"
const val BuiltInPackName = "Mio 小团子"
const val BuiltInNeonCatPath = "builtin:neon_cat"
const val BuiltInNeonCatName = "霓虹黑猫"
const val BuiltInGhostCatPath = "builtin:ghost_cat"
const val BuiltInGhostCatName = "幽灵小猫"

enum class PetClipId(val key: String, val label: String) {
    Idle("idle", "待机"),
    Walk("walk", "走路"),
    Climb("climb", "爬墙"),
    Peek("peek", "探头"),
    Drag("drag", "拎起"),
    Fall("fall", "下落"),
    Poke("poke", "互动"),
    Thinking("thinking", "思考"),
    Working("working", "工作"),
    Waiting("waiting", "等待"),
    Done("done", "开心"),
    Error("error", "委屈");

    companion object {
        fun fromKey(key: String): PetClipId? = entries.firstOrNull { it.key.equals(key, ignoreCase = true) }

        fun fallbackOrder(id: PetClipId): List<PetClipId> = when (id) {
            Idle -> listOf(Idle)
            Walk -> listOf(Walk, Idle)
            Climb -> listOf(Climb, Walk, Idle)
            Peek -> listOf(Peek, Idle)
            Drag -> listOf(Drag, Fall, Idle)
            Fall -> listOf(Fall, Drag, Idle)
            Poke -> listOf(Poke, Done, Idle)
            Thinking -> listOf(Thinking, Working, Idle)
            Working -> listOf(Working, Thinking, Idle)
            Waiting -> listOf(Waiting, Thinking, Idle)
            Done -> listOf(Done, Poke, Idle)
            Error -> listOf(Error, Idle)
        }
    }
}

enum class PetFacing { Left, Right }

data class PetAnchorRatio(val x: Float = 0.5f, val y: Float = 0.92f)

data class PetPackEntry(
    val path: String,
    val name: String,
    val builtIn: Boolean = false,
    val clipCount: Int = 0,
) {
    val id: String get() = if (builtIn) path else path.substringBefore('/')
}

fun List<PetPackEntry>.selectedPack(path: String?): PetPackEntry? {
    if (isEmpty()) return null
    val match = path?.let { saved ->
        firstOrNull { it.path == saved || (!it.builtIn && it.id == saved.substringBefore('/')) }
    }
    return match ?: firstOrNull { it.builtIn } ?: first()
}

sealed interface PetClipSpec {
    val fps: Float
    val loop: Boolean

    data class SpriteSheet(
        val file: String,
        val cols: Int,
        val rows: Int,
        val frames: Int,
        val startRow: Int = 0,
        override val fps: Float,
        override val loop: Boolean,
    ) : PetClipSpec

    data class Frames(
        val files: List<String>,
        override val fps: Float,
        override val loop: Boolean,
    ) : PetClipSpec
}

data class PetPackManifest(
    val id: String,
    val name: String,
    val frameWidth: Int,
    val frameHeight: Int,
    val anchor: PetAnchorRatio,
    val defaultFacing: PetFacing,
    val clips: Map<PetClipId, PetClipSpec>,
    val lines: Map<PetClipId, List<String>>,
)

private val manifestJson = Json { ignoreUnknownKeys = true }

fun parsePetPackManifest(
    rawText: String,
    packDir: File? = null,
    verifyFiles: Boolean = false,
): PetPackManifest {
    val root = manifestJson.parseToJsonElement(rawText) as? JsonObject
        ?: throw IllegalArgumentException("manifest.json 格式无效")
    val schema = root.stringField("schema")
    require(schema == MioPetSchema) { "请导入 $MioPetSchema 格式的 Mio 动画包" }

    val name = root.stringField("name")?.trim()?.takeIf { it.isNotEmpty() }
        ?: throw IllegalArgumentException("动画包缺少 name 字段")
    val id = root.stringField("id")?.trim()?.takeIf { it.isNotEmpty() } ?: name
    val frameWidth = root.intField("frameWidth") ?: throw IllegalArgumentException("缺少有效的 frameWidth")
    val frameHeight = root.intField("frameHeight") ?: throw IllegalArgumentException("缺少有效的 frameHeight")
    require(frameWidth in MinFramePx..MaxFramePx && frameHeight in MinFramePx..MaxFramePx) {
        "帧尺寸需在 ${MinFramePx}..${MaxFramePx}px 之间"
    }

    val anchorObj = root["anchor"] as? JsonObject
    val anchor = PetAnchorRatio(
        x = (anchorObj?.floatField("x") ?: 0.5f).coerceIn(0f, 1f),
        y = (anchorObj?.floatField("y") ?: 0.92f).coerceIn(0f, 1f),
    )
    val facing = if (root.stringField("defaultFacing").equals("left", ignoreCase = true)) {
        PetFacing.Left
    } else {
        PetFacing.Right
    }

    val clipsObj = root["clips"] as? JsonObject ?: throw IllegalArgumentException("动画包缺少 clips 定义")
    val clips = buildMap {
        clipsObj.forEach { (key, element) ->
            val clipId = PetClipId.fromKey(key) ?: return@forEach
            val obj = element as? JsonObject ?: throw IllegalArgumentException("动作 $key 配置无效")
            put(clipId, parseClipSpec(clipId, obj, packDir, verifyFiles))
        }
    }
    require(PetClipId.Idle in clips) { "动画包必须包含 idle 动作" }

    val linesObj = root["lines"] as? JsonObject
    val lines = buildMap {
        linesObj?.forEach { (key, element) ->
            val clipId = PetClipId.fromKey(key) ?: return@forEach
            val items = (element as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.takeIf(String::isNotEmpty) }
                .orEmpty()
            if (items.isNotEmpty()) put(clipId, items)
        }
    }

    return PetPackManifest(id, name, frameWidth, frameHeight, anchor, facing, clips, lines)
}

private fun parseClipSpec(
    clipId: PetClipId,
    obj: JsonObject,
    packDir: File?,
    verifyFiles: Boolean,
): PetClipSpec {
    val type = obj.stringField("type")?.lowercase() ?: "spritesheet"
    val fps = (obj.floatField("fps") ?: DefaultFps).coerceIn(1f, MaxFps)
    val loop = obj.booleanField("loop") ?: (clipId !in OneShotClips)
    return when (type) {
        "spritesheet" -> {
            val file = obj.stringField("file")?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw IllegalArgumentException("动作 ${clipId.key} 缺少 file")
            val cols = obj.intField("cols") ?: 1
            val rows = obj.intField("rows") ?: 1
            val startRow = obj.intField("startRow") ?: 0
            require(cols in 1..MaxSheetGrid && rows in 1..MaxSheetGrid) { "动作 ${clipId.key} 精灵图网格超限" }
            require(startRow in 0 until rows) { "动作 ${clipId.key} startRow 越界" }
            val maxFrames = (rows - startRow) * cols
            val frames = obj.intField("frames") ?: maxFrames
            require(frames in 1..maxFrames) { "动作 ${clipId.key} 帧数配置无效" }
            validateRelativeAsset(file, packDir, verifyFiles)
            PetClipSpec.SpriteSheet(file, cols, rows, frames, startRow, fps, loop)
        }
        "frames" -> {
            val files = (obj["files"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.takeIf(String::isNotEmpty) }
                .orEmpty()
            require(files.isNotEmpty() && files.size <= MaxFramesPerClip) { "动作 ${clipId.key} 帧列表无效" }
            files.forEach { validateRelativeAsset(it, packDir, verifyFiles) }
            PetClipSpec.Frames(files, fps, loop)
        }
        else -> throw IllegalArgumentException("不支持的动作类型: $type")
    }
}

fun validateRelativeAsset(relativePath: String, packDir: File?, verifyFiles: Boolean) {
    require(!relativePath.startsWith('/') && !relativePath.contains('\\')) { "资源路径无效: $relativePath" }
    val segments = relativePath.split('/')
    require(segments.none { it.isEmpty() || it == "." || it == ".." }) { "资源路径非法: $relativePath" }
    val lower = relativePath.lowercase()
    require(lower.endsWith(".png") || lower.endsWith(".webp")) { "仅支持 PNG/WebP 帧资源: $relativePath" }
    if (verifyFiles && packDir != null) {
        val root = packDir.canonicalFile
        val resolved = File(root, relativePath).canonicalFile
        require(resolved.toPath().startsWith(root.toPath()) && resolved.isFile) { "缺少资源文件: $relativePath" }
    }
}

private fun JsonObject.stringField(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.intField(name: String): Int? = (this[name] as? JsonPrimitive)?.intOrNull
private fun JsonObject.floatField(name: String): Float? = (this[name] as? JsonPrimitive)?.floatOrNull
private fun JsonObject.booleanField(name: String): Boolean? = (this[name] as? JsonPrimitive)?.booleanOrNull

private val OneShotClips = setOf(PetClipId.Poke, PetClipId.Done, PetClipId.Error)
private const val DefaultFps = 8f
private const val MaxFps = 30f
private const val MinFramePx = 16
private const val MaxFramePx = 1024
private const val MaxSheetGrid = 64
private const val MaxFramesPerClip = 120
