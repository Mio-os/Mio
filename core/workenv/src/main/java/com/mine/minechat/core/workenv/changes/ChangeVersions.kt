package com.mine.minechat.core.workenv.changes

import com.mine.minechat.core.domain.workspace.ChangeFile
import java.io.File

internal class ChangeVersions(ops: List<Operation>) {
    val before = linkedMapOf<String, Version?>()
    val after = linkedMapOf<String, Version?>()
    val softParents = mutableSetOf<String>()
    val discontinuities = mutableSetOf<String>()
    private val origins = mutableMapOf<String, String>()
    val changed: List<String> get() = before.keys.filter { before[it] != after[it] }

    init {
        for (op in ops) {
            softParents += op.parents
            val oldOrigins = if (op.move) origins.toMap() else emptyMap()
            for (path in op.before.keys + op.after.keys) {
                val old = op.before[path]
                val new = op.after[path]
                if (old == new) continue
                if (path in after && after[path] != old) discontinuities += path
                if (path !in before) before[path] = old
                after[path] = new
                if (new == null) origins.remove(path)
            }
            if (op.move) {
                val (src, dst) = op.paths
                for ((path, version) in op.before) {
                    if (path != src && !path.startsWith("$src/")) continue
                    val target = dst + path.removePrefix(src)
                    if (op.after[target] == version && path !in op.after) origins[target] = oldOrigins[path] ?: path
                }
            }
        }
        softParents.removeAll { before[it] != null || after[it] != directory }
    }

    fun files(store: ChangeStorage, folder: File): List<ChangeFile> {
        val changed = changed.toSet()
        val moved = origins.filter { (dst, src) ->
            dst != src && dst in changed && src in changed && before[src] != null && after[src] == null && before[dst] == null
        }
        val sources = moved.values.toSet()
        val nonEmptyDirectories = buildSet {
            for (item in changed) {
                var parent = item.substringBeforeLast('/', "")
                while (parent.isNotEmpty() && add(parent)) parent = parent.substringBeforeLast('/', "")
            }
        }
        return (changed - softParents - sources).sorted().mapNotNull { path ->
            val source = moved[path]
            val old = before[source ?: path]
            val new = after[path]
            if ((old == null || old == directory) && (new == null || new == directory)) {
                if (path in nonEmptyDirectories) return@mapNotNull null
                return@mapNotNull ChangeFile(path, source, kind = "directory")
            }
            val count = diff(store, folder, source ?: path, path, false)
            ChangeFile(path, source, count.added, count.removed, if (count.binary) "binary" else "text")
        }
    }

    fun diff(store: ChangeStorage, folder: File, source: String, path: String, details: Boolean): LineDelta =
        ChangeDiff.compare(
            before[source]?.takeUnless { it == directory }?.let { store.blob(folder, it) },
            after[path]?.takeUnless { it == directory }?.let { store.blob(folder, it) }, details,
        )
}
