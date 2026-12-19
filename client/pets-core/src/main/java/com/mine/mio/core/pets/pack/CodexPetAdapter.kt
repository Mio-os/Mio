package com.mine.mio.core.pets.pack

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.io.File

const val CodexManifestFileName = "pet.json"

private val codexJson = Json { ignoreUnknownKeys = true }

/**
 * 统一动画包入口：按清单文件名自动识别 Mio 原生包（manifest.json）或 Codex/DSH 通用精灵图包（pet.json）。
 */
fun parsePetPackDescriptor(
    descriptorFile: File,
    verifyFiles: Boolean = false,
): PetPackManifest {
    val fileLength = descriptorFile.length()
    require(fileLength <= MaxManifestFileBytes) {
        "动画包清单超过上限（${MaxManifestFileBytes / 1024} KB）：${descriptorFile.name}"
    }
    val raw = descriptorFile.readText()
    val packDir = descriptorFile.parentFile
    return when (descriptorFile.name) {
        ManifestFileName -> parsePetPackManifest(raw, packDir, verifyFiles)
        CodexManifestFileName -> parseCodexPetManifest(raw, packDir, verifyFiles)
        else -> throw IllegalArgumentException("不支持的动画包清单: ${descriptorFile.name}")
    }
}

/**
 * Codex / Petdex / DSH 通用桌宠包（pet.json + spritesheet.webp）解析适配：
 * - v1：8 列 × 9 行（1536×1872，单格 192×208）
 * - v2：8 列 × 11 行（1536×2288，单格 192×208，新增 9-10 行方向视线）
 */
fun parseCodexPetManifest(
    rawText: String,
    packDir: File? = null,
    verifyFiles: Boolean = false,
): PetPackManifest {
    val root = codexJson.parseToJsonElement(rawText) as? JsonObject
        ?: throw IllegalArgumentException("pet.json 格式无效")
    val id = root.codexString("id")?.trim()?.takeIf { it.isNotEmpty() }
    val name = root.codexString("displayName")?.trim()?.takeIf { it.isNotEmpty() }
        ?: root.codexString("name")?.trim()?.takeIf { it.isNotEmpty() }
        ?: id
        ?: throw IllegalArgumentException("pet.json 缺少 displayName 或 id")

    val sheetFile = resolveCodexSpritesheet(root, packDir)
    validateRelativeAsset(sheetFile, packDir, verifyFiles)

    val version = root.codexInt("spriteVersionNumber") ?: 1
    val rows = if (version >= 2) CodexV2Rows else CodexV1Rows

    fun rowClip(row: Int, frames: Int, fps: Float, loop: Boolean) = PetClipSpec.SpriteSheet(
        file = sheetFile,
        cols = CodexCols,
        rows = rows,
        frames = frames,
        startRow = row,
        fps = fps,
        loop = loop,
    )

    val clips = mapOf(
        PetClipId.Idle to rowClip(row = 0, frames = 6, fps = 6f, loop = true),
        PetClipId.Walk to rowClip(row = 1, frames = 8, fps = 8f, loop = true),
        PetClipId.Poke to rowClip(row = 3, frames = 4, fps = 8f, loop = false),
        PetClipId.Drag to rowClip(row = 8, frames = 6, fps = 6f, loop = true),
        PetClipId.Fall to rowClip(row = 5, frames = 8, fps = 8f, loop = true),
        PetClipId.Done to rowClip(row = 4, frames = 5, fps = 10f, loop = false),
        PetClipId.Error to rowClip(row = 5, frames = 8, fps = 8f, loop = false),
        PetClipId.Waiting to rowClip(row = 6, frames = 6, fps = 6f, loop = true),
        PetClipId.Working to rowClip(row = 7, frames = 6, fps = 10f, loop = true),
        PetClipId.Thinking to rowClip(row = 8, frames = 6, fps = 6f, loop = true),
    )

    return PetPackManifest(
        id = id ?: name,
        name = name,
        frameWidth = CodexCellWidth,
        frameHeight = CodexCellHeight,
        anchor = PetAnchorRatio(0.5f, 0.92f),
        defaultFacing = PetFacing.Right,
        clips = clips,
        lines = emptyMap(),
    )
}

private fun resolveCodexSpritesheet(root: JsonObject, packDir: File?): String {
    val declared = root.codexString("spritesheetPath")?.trim()?.takeIf { it.isNotEmpty() }
        ?: root.codexString("spritesheet")?.trim()?.takeIf { it.isNotEmpty() }
    if (declared != null) return declared.removePrefix("./")
    if (packDir != null) {
        if (File(packDir, DefaultCodexWebp).isFile) return DefaultCodexWebp
        if (File(packDir, DefaultCodexPng).isFile) return DefaultCodexPng
    }
    return DefaultCodexWebp
}

private fun JsonObject.codexString(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.codexInt(name: String): Int? =
    (this[name] as? JsonPrimitive)?.intOrNull

private const val DefaultCodexWebp = "spritesheet.webp"
private const val DefaultCodexPng = "spritesheet.png"
private const val CodexCols = 8
private const val CodexV1Rows = 9
private const val CodexV2Rows = 11
private const val CodexCellWidth = 192
private const val CodexCellHeight = 208
private const val MaxManifestFileBytes = 2L * 1024 * 1024
