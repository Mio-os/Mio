package com.mine.mio.core.pets.pack

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PetPackArchiveTest {
    @TempDir lateinit var temp: File

    @Test fun `parses valid mio-pet-v1 manifest with spritesheet and frames`() {
        val dir = File(temp, "valid").apply { mkdirs() }
        File(dir, "idle.webp").writeBytes(byteArrayOf(1, 2, 3))
        File(dir, "walk_0.png").writeBytes(byteArrayOf(1, 2, 3))
        File(dir, "walk_1.png").writeBytes(byteArrayOf(1, 2, 3))
        val raw = """
            {
              "schema": "mio-pet-v1",
              "id": "fish",
              "name": "大肥鱼",
              "frameWidth": 256,
              "frameHeight": 256,
              "defaultFacing": "left",
              "clips": {
                "idle": { "type": "spritesheet", "file": "idle.webp", "cols": 4, "rows": 1, "frames": 4, "fps": 6 },
                "walk": { "type": "frames", "files": ["walk_0.png", "walk_1.png"], "fps": 10, "loop": true }
              },
              "lines": {
                "poke": ["咕噜咕噜~"]
              }
            }
        """.trimIndent()

        val manifest = parsePetPackManifest(raw, dir, verifyFiles = true)
        assertEquals("大肥鱼", manifest.name)
        assertEquals(PetFacing.Left, manifest.defaultFacing)
        assertEquals(2, manifest.clips.size)
        assertTrue(manifest.clips[PetClipId.Idle] is PetClipSpec.SpriteSheet)
        assertTrue(manifest.clips[PetClipId.Walk] is PetClipSpec.Frames)
        assertEquals(listOf("咕噜咕噜~"), manifest.lines[PetClipId.Poke])
    }

    @Test fun `rejects wrong schema or missing idle clip`() {
        val wrongSchema = """{"schema":"other-v1","name":"x","frameWidth":128,"frameHeight":128,"clips":{"idle":{"type":"spritesheet","file":"a.png"}}}"""
        assertThrows(IllegalArgumentException::class.java) { parsePetPackManifest(wrongSchema) }

        val noIdle = """{"schema":"mio-pet-v1","name":"x","frameWidth":128,"frameHeight":128,"clips":{"walk":{"type":"spritesheet","file":"a.png"}}}"""
        assertThrows(IllegalArgumentException::class.java) { parsePetPackManifest(noIdle) }
    }

    @Test fun `zip extractor extracts valid archive and blocks zip slip`() {
        val goodZip = buildZip(
            "pet/manifest.json" to """{"schema":"mio-pet-v1"}""",
            "pet/idle.png" to "png",
        )
        val out = File(temp, "extract").apply { mkdirs() }
        val manifestPath = extractPetPackArchive(ByteArrayInputStream(goodZip), out)
        assertEquals("pet/manifest.json", manifestPath)

        val evilZip = buildZip("../escape.txt" to "bad")
        val out2 = File(temp, "extract2").apply { mkdirs() }
        assertThrows(IllegalArgumentException::class.java) {
            extractPetPackArchive(ByteArrayInputStream(evilZip), out2)
        }
    }

    @Test fun `fallback order always terminates at Idle`() {
        PetClipId.entries.forEach { clip ->
            val order = PetClipId.fallbackOrder(clip)
            assertEquals(clip, order.first())
            assertEquals(PetClipId.Idle, order.last())
        }
    }

    @Test fun `auto-detects and parses Codex pet json v1 and v2 archives`() {
        val v2Zip = buildZip(
            "fish-pet/pet.json" to """
                {
                  "id": "deepseek-fish",
                  "displayName": "大肥鱼",
                  "spriteVersionNumber": 2,
                  "spritesheetPath": "spritesheet.webp"
                }
            """.trimIndent(),
            "fish-pet/spritesheet.webp" to "webp",
        )
        val out = File(temp, "codex_v2").apply { mkdirs() }
        val descriptorRel = extractPetPackArchive(ByteArrayInputStream(v2Zip), out)
        assertEquals("fish-pet/pet.json", descriptorRel)

        val manifest = parsePetPackDescriptor(File(out, descriptorRel), verifyFiles = true)
        assertEquals("大肥鱼", manifest.name)
        assertEquals(192, manifest.frameWidth)
        assertEquals(208, manifest.frameHeight)

        val idle = manifest.clips[PetClipId.Idle] as PetClipSpec.SpriteSheet
        assertEquals(0, idle.startRow)
        assertEquals(6, idle.frames)
        assertEquals(11, idle.rows)

        val working = manifest.clips[PetClipId.Working] as PetClipSpec.SpriteSheet
        assertEquals(7, working.startRow)
        assertEquals(6, working.frames)

        val thinking = manifest.clips[PetClipId.Thinking] as PetClipSpec.SpriteSheet
        assertEquals(8, thinking.startRow)
        assertEquals(6, thinking.frames)

        val v1 = parseCodexPetManifest("""{"id":"claude","displayName":"Claude","spritesheetPath":"./spritesheet.png"}""")
        assertEquals(9, (v1.clips[PetClipId.Idle] as PetClipSpec.SpriteSheet).rows)
        assertEquals("spritesheet.png", (v1.clips[PetClipId.Idle] as PetClipSpec.SpriteSheet).file)
    }

    @Test fun `mio manifest supports startRow and takes precedence over pet json`() {
        val raw = """
            {
              "schema": "mio-pet-v1",
              "name": "multi-row",
              "frameWidth": 128,
              "frameHeight": 128,
              "clips": {
                "idle": { "type": "spritesheet", "file": "atlas.webp", "cols": 8, "rows": 4, "startRow": 0, "frames": 6 },
                "walk": { "type": "spritesheet", "file": "atlas.webp", "cols": 8, "rows": 4, "startRow": 2, "frames": 8 }
              }
            }
        """.trimIndent()
        val parsed = parsePetPackManifest(raw)
        assertEquals(2, (parsed.clips[PetClipId.Walk] as PetClipSpec.SpriteSheet).startRow)

        val badRow = raw.replace("\"startRow\": 2", "\"startRow\": 4")
        assertThrows(IllegalArgumentException::class.java) { parsePetPackManifest(badRow) }

        val dualZip = buildZip(
            "dual/manifest.json" to raw,
            "dual/pet.json" to """{"id":"fallback","displayName":"Fallback"}""",
            "dual/atlas.webp" to "webp",
        )
        val out = File(temp, "dual").apply { mkdirs() }
        assertEquals("dual/manifest.json", extractPetPackArchive(ByteArrayInputStream(dualZip), out))
    }

    @Test fun `file repository installs lists and deletes packs in pure JVM`() = runBlocking {
        val repo = PetPackFileRepository(File(temp, "packs"))
        val builtInCount = repo.builtInEntries.size
        assertEquals(3, builtInCount)
        assertEquals(null, repo.resolveDescriptor(BuiltInNeonCatPath))
        assertEquals(null, repo.resolveDescriptor(BuiltInGhostCatPath))

        val zip = buildZip(
            "fish/pet.json" to """{"id":"fish","displayName":"大肥鱼","spriteVersionNumber":2}""",
            "fish/spritesheet.webp" to "webp",
        )
        val installedPath = repo.installArchive(ByteArrayInputStream(zip))
        val entries = repo.installed()
        assertEquals(builtInCount + 1, entries.size)
        assertTrue(entries.take(builtInCount).all { it.builtIn })
        assertEquals(BuiltInNeonCatPath, entries.selectedPack(BuiltInNeonCatPath)?.path)
        assertEquals(BuiltInGhostCatPath, entries.selectedPack(BuiltInGhostCatPath)?.path)
        val external = entries.last()
        assertEquals("大肥鱼", external.name)
        assertEquals(installedPath, external.path)

        repo.delete(external)
        assertEquals(builtInCount, repo.installed().size)
    }

    @Test fun `parsePetPackDescriptor rejects oversized manifest before reading`() {
        val oversized = File(temp, "pet.json")
        oversized.writeBytes(ByteArray(2 * 1024 * 1024 + 1) { ' '.code.toByte() })
        val err = kotlin.runCatching { parsePetPackDescriptor(oversized) }.exceptionOrNull()
        assertTrue(err is IllegalArgumentException)
        assertTrue(err?.message?.contains("上限") == true)
    }

    private fun buildZip(vararg files: Pair<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zip ->
            files.forEach { (name, body) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
        }
        return bos.toByteArray()
    }
}
