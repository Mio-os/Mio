package com.mine.mio.feature.pets.pack

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.mine.mio.core.pets.pack.LoadedPetPack
import com.mine.mio.core.pets.pack.PetPackEntry
import com.mine.mio.core.pets.pack.PetPackFileRepository
import com.mine.mio.core.pets.pack.parsePetPackDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/**
 * Android 桌宠包仓库薄壳：文件与 ZIP 逻辑全部委托纯 JVM [PetPackFileRepository]，仅补 Android Uri 与 Bitmap 解码。
 */
internal class PetPackStore(
    root: File,
    private val openArchive: (Uri) -> InputStream?,
    private val openAsset: (String) -> InputStream? = { null },
) {
    constructor(context: Context) : this(
        File(context.filesDir, "pet_packs"),
        context.contentResolver::openInputStream,
        { path -> runCatching { context.assets.open(path) }.getOrNull() },
    )

    private val repo = PetPackFileRepository(root)
    val builtInEntry: PetPackEntry get() = repo.builtInEntry
    val builtInEntries: List<PetPackEntry> get() = repo.builtInEntries

    suspend fun installed(): List<PetPackEntry> = repo.installed()

    suspend fun load(path: String?, targetEdgePx: Int): LoadedPetPack<Bitmap> = withContext(Dispatchers.IO) {
        val resolvedEdge = targetEdgePx.coerceIn(MinRenderEdgePx, MaxRenderEdgePx)
        val descriptor = repo.resolveDescriptor(path)
            ?: return@withContext generateBuiltInPack(path, resolvedEdge)
        val manifest = parsePetPackDescriptor(descriptor, verifyFiles = true)
        val entry = PetPackEntry(requireNotNull(path), manifest.name, builtIn = false, clipCount = manifest.clips.size)
        decodeExternalPetPack(descriptor, manifest, entry, resolvedEdge)
    }

    private fun generateBuiltInPack(path: String?, edgePx: Int): LoadedPetPack<Bitmap> {
        val entry = builtInEntries.firstOrNull { it.path == path } ?: builtInEntry
        val assetPath = BuiltInSpritePack.assetPathFor(entry.path)
        if (assetPath != null) {
            val stream = openAsset(assetPath)
            if (stream != null) return BuiltInSpritePack.load(entry, stream)
        }
        return BuiltInMioPack.generate(builtInEntry, edgePx)
    }

    suspend fun import(uri: Uri): String = withContext(Dispatchers.IO) {
        val input = openArchive(uri) ?: error("无法读取 ZIP")
        repo.installArchive(input, ::verifyPackImages)
    }

    suspend fun delete(entry: PetPackEntry) = repo.delete(entry)
}

private const val MinRenderEdgePx = 192
private const val MaxRenderEdgePx = 384
