package com.mine.minechat.feature.pets.model

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PetArchiveTest {
    @TempDir
    lateinit var temp: File

    @Test
    fun `nested model path survives moving the staging directory`() = runTest {
        val staging = File(temp, "./staging").apply { mkdir() }
        val bytes = zip(
            "model/avatar.model3.json" to validManifest,
            "model/avatar.moc3" to "MOC3",
            "model/textures/texture.png" to "texture",
        )
        val manifestPath = extractPetArchive(bytes.inputStream(), staging)
        val destination = File(temp, "installed")
        assertEquals("model/avatar.model3.json", manifestPath)
        inspectPetModel(File(staging, manifestPath), staging, verifyResources = true)
        assertTrue(staging.renameTo(destination))

        val store = PetModelStore(temp) { error("Archive input is not used when loading") }
        val model = store.load("installed/$manifestPath")
        assertEquals(listOf("MouthOpen"), model?.mouthParameters)
    }

    @Test
    fun `saved model paths outside the import directory are rejected without throwing`() = runTest {
        val root = File(temp, "models").apply { mkdir() }
        File(temp, "outside.model3.json").writeText(validManifest)
        val store = PetModelStore(root) { error("Archive input is not used when loading") }

        assertNull(store.load("../outside.model3.json"))
    }

    @Test
    fun `deleting a model removes its entire package and keeps other models`() = runTest {
        val archive = zip(
            "nested/avatar.model3.json" to validManifest,
            "nested/avatar.moc3" to "MOC3",
            "nested/textures/texture.png" to "texture",
        )
        for (id in listOf("keep", "remove")) {
            val directory = File(temp, id).apply { mkdir() }
            extractPetArchive(archive.inputStream(), directory)
        }
        val store = PetModelStore(temp) { error("Archive input is not used for installed models") }
        val target = store.installed().single { it.id == "remove" }

        store.delete(target)

        assertFalse(File(temp, target.id).exists())
        assertEquals(listOf("keep"), store.installed().map { it.id })
    }

    @Test
    fun `ZIP traversal is rejected before an external file is created`() = runTest {
        reject("../outside.txt" to "outside")
        assertFalse(File(temp.parentFile, "outside.txt").exists())
    }

    @Test
    fun `multiple model manifests reject ambiguous import`() = runTest {
        reject("one.model3.json" to validManifest, "two.model3.json" to validManifest)
    }

    @Test
    fun `size cap measures bytes after decompression`() = runTest {
        val failure = runCatching {
            extractPetArchive(zip("big.model3.json" to "a".repeat(500)).inputStream(), temp, maxBytes = 100)
        }.exceptionOrNull()
        assertInstanceOf(IllegalArgumentException::class.java, failure)
    }

    @Test
    fun `a directory entry cannot hide compressed file data`() = runTest {
        reject("models/" to "not a directory")
    }

    @Test
    fun `a model must have its MOC and texture resources within its imported archive`() = runTest {
        val missing = extract("avatar.model3.json" to validManifest, "avatar.moc3" to "MOC3")
        assertInstanceOf(
            IllegalArgumentException::class.java,
            runCatching { inspectPetModel(missing, temp, verifyResources = true) }.exceptionOrNull(),
        )
        val traversal = validManifest.replace("avatar.moc3", "../avatar.moc3")
        missing.writeText(traversal)
        assertInstanceOf(
            IllegalArgumentException::class.java,
            runCatching { inspectPetModel(missing, temp, verifyResources = true) }.exceptionOrNull(),
        )
    }

    @Test
    fun `mixed case duplicate paths cannot overwrite extracted model files`() = runTest {
        reject("Avatar.model3.json" to validManifest, "avatar.model3.json" to validManifest)
    }

    @Test
    fun `declared lipsync wins and fallback applies only to a real standard parameter`() {
        val parameters = listOf("Head", "ParamMouthOpenY", "MouthOpen")
        assertEquals(listOf(2), mouthParameterIndexes(parameters, listOf("MouthOpen", "Unknown", "MouthOpen")))
        assertEquals(listOf(1), mouthParameterIndexes(parameters, listOf("Unknown")))
        assertEquals(emptyList<Int>(), mouthParameterIndexes(listOf("Head"), emptyList()))
    }

    private suspend fun extract(vararg files: Pair<String, String>): File =
        File(temp, extractPetArchive(zip(*files).inputStream(), temp))

    private suspend fun reject(vararg files: Pair<String, String>) {
        assertInstanceOf(IllegalArgumentException::class.java, runCatching { extract(*files) }.exceptionOrNull())
    }

    private fun zip(vararg files: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { output ->
        ZipOutputStream(output).use { zip ->
            files.forEach { (path, text) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
    }.toByteArray()
}

private const val validManifest = """
    {
      "Version": 3,
      "FileReferences": {"Moc": "avatar.moc3", "Textures": ["textures/texture.png"]},
      "Groups": [{"Target": "Parameter", "Name": "LipSync", "Ids": ["MouthOpen"]}]
    }
"""
