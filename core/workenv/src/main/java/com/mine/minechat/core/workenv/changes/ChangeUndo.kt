package com.mine.minechat.core.workenv.changes

import java.io.File
import java.io.IOException
import java.nio.file.Files

internal class UndoConflict(val path: String) : IOException("文件已变更：$path")

internal class ChangeUndo(private val tree: ChangeTree, private val versions: ChangeVersions) {
    private val paths = versions.changed.toSet()
    fun conflicts(): List<String> {
        val conflicts = versions.discontinuities.toMutableSet()
        val parents = mutableSetOf<String>()
        for (path in paths) {
            if (versions.before[path] != null) {
                var parent = path.substringBeforeLast('/', "")
                while (parent.isNotEmpty() && parents.add(parent)) {
                    if (parent !in paths) {
                        val exists = try { tree.target(parent).isDirectory } catch (_: UnsupportedEntry) { false }
                        if (!exists) conflicts += parent
                    }
                    parent = parent.substringBeforeLast('/', "")
                }
            }
            val current = try { tree.node(path) } catch (_: UnsupportedEntry) { conflicts += path; continue }
            if (current != versions.after[path]) conflicts += path
            if (current == directory && versions.before[path] != directory && path !in versions.softParents) {
                tree.children(path).filter { "$path/$it" !in paths }.mapTo(conflicts) { "$path/$it" }
            }
        }
        return conflicts.sorted()
    }

    /** Each step accepts only either side of the recorded mutation, including after process death. */
    fun restore(desired: Map<String, Version?>, opposite: Map<String, Version?>) {
        val descending = paths.sortedByDescending { it.count { c -> c == '/' } }
        for (path in descending) {
            val current = tree.node(path)
            val target = desired[path]
            if (current == target) continue
            val previous = opposite[path]
            val betweenTypes = current == null && target != null && previous != null && target.kind != previous.kind
            if (current != previous && !betweenTypes) throw UndoConflict(path)
            if (current == null || (target != null && target.kind == current.kind)) continue
            if (current == directory && path in versions.softParents && tree.children(path).isNotEmpty()) continue
            Files.delete(tree.target(path).toPath())
        }
        for (path in descending.asReversed()) {
            val wanted = desired[path] ?: continue
            val current = tree.node(path)
            if (current == wanted) continue
            if (current != null && current != opposite[path]) throw UndoConflict(path)
            tree.put(path, wanted)
        }
    }

    fun execute(store: ChangeStorage, file: File, record: Manifest): String? {
        val blocked = conflicts()
        if (blocked.isNotEmpty()) return "文件已变更：" + blocked.joinToString("、")
        store.save(file, record.copy(state = "undoing"))
        try {
            restore(versions.before, versions.after)
            store.save(file, record.copy(state = "undone"))
        } catch (failure: Exception) {
            restore(versions.after, versions.before)
            store.save(file, record)
            throw failure
        }
        return null
    }
}
