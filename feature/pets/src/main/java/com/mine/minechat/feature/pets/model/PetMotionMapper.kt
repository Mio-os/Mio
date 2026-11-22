package com.mine.minechat.feature.pets.model

import com.mine.minechat.core.model.log.MineLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 幂等补全裸模型声明：
 * 许多第三方模型包在目录里自带 *.motion3.json / *.exp3.json，但未写入 model3.json 的 FileReferences。
 * Cubism 原生层只认 model3.json，加载前按需补写声明（动作归入 "Auto" 组，带 0.5s 淡入淡出）。
 */
internal object PetMotionMapper {
    private const val FadeSeconds = 0.5
    private const val AutoMotionGroup = "Auto"

    fun patchMissingDeclarations(manifest: File) {
        val modelDir = manifest.parentFile ?: return
        try {
            val root = JSONObject(manifest.readText())
            val refs = root.optJSONObject("FileReferences") ?: return
            var dirty = false

            if (!hasDeclaredMotions(refs)) {
                val motionFiles = scanRelativeFiles(modelDir, ".motion3.json")
                if (motionFiles.isNotEmpty()) {
                    val entries = JSONArray()
                    motionFiles.forEach { file ->
                        entries.put(
                            JSONObject()
                                .put("File", file)
                                .put("FadeInTime", FadeSeconds)
                                .put("FadeOutTime", FadeSeconds),
                        )
                    }
                    refs.put("Motions", JSONObject().put(AutoMotionGroup, entries))
                    dirty = true
                }
            }

            if (!hasDeclaredExpressions(refs)) {
                val expFiles = scanRelativeFiles(modelDir, ".exp3.json")
                if (expFiles.isNotEmpty()) {
                    val entries = JSONArray()
                    expFiles.forEach { file ->
                        val name = file.substringAfterLast('/').removeSuffix(".exp3.json")
                        entries.put(JSONObject().put("Name", name).put("File", file))
                    }
                    refs.put("Expressions", entries)
                    dirty = true
                }
            }

            if (dirty) {
                root.put("FileReferences", refs)
                writeTextAtomically(manifest, root.toString(2))
            }
        } catch (e: Exception) {
            MineLog.w("Pets", "补全模型动作/表情声明失败，按原样加载", e)
        }
    }

    private fun hasDeclaredMotions(refs: JSONObject): Boolean {
        val groups = refs.optJSONObject("Motions") ?: return false
        return groups.keys().asSequence().any { key -> (groups.optJSONArray(key)?.length() ?: 0) > 0 }
    }

    private fun hasDeclaredExpressions(refs: JSONObject): Boolean =
        (refs.optJSONArray("Expressions")?.length() ?: 0) > 0

    private fun scanRelativeFiles(modelDir: File, suffix: String): List<String> =
        modelDir.walkTopDown()
            .filter { file ->
                file.isFile && file.name.endsWith(suffix) &&
                    !file.relativeTo(modelDir).invariantSeparatorsPath.startsWith("__MACOSX/")
            }
            .map { it.relativeTo(modelDir).invariantSeparatorsPath }
            .sorted()
            .toList()
}
