package com.mine.mio.core.contentui

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * 静态架构门禁：
 * 1) 禁止在 core:contentui 与 feature:chat/message 渲染链路裸用 produceState（必须走 rememberStablePrepared 或 ContentSession）；
 * 2) 禁止在 core:contentui/render 内绕过 ForEachKeyedBlock 手写嵌套块 key(child.blockId) 循环；
 * 3) 强制全仓 UI 生产代码中的 Lazy items/itemsIndexed 一律显式传入稳定 key=。
 */
class StablePreparationGateTest {

    @Test
    fun `内容渲染链路禁止裸用 produceState 防更新瞬间归 null 闪占位`() {
        val root = repoRoot()
        val scanDirs = listOf(
            File(root, "client/contentui/src/main"),
            File(root, "feature/chat/src/main/java/com/mine/mio/feature/chat/message"),
        )
        val rawProduceState = Regex("""\bproduceState\s*(?:<[^>]+>)?\s*\(""")
        val violations = mutableListOf<String>()
        for (dir in scanDirs) {
            assertTrue(dir.isDirectory, "Missing scan directory: ${dir.absolutePath}")
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    val stripped = stripComments(file.readText())
                    if (rawProduceState.containsMatchIn(stripped)) {
                        violations += file.relativeTo(root).path
                    }
                }
        }
        assertTrue(
            violations.isEmpty(),
            "Raw produceState(...) is forbidden in contentui/chat message rendering (use rememberStablePrepared instead): $violations",
        )
    }

    @Test
    fun `渲染层嵌套 DocumentBlock 子块循环必须经由 ForEachKeyedBlock 统一防重键`() {
        val root = repoRoot()
        val renderDir = File(root, "client/contentui/src/main/java/com/mine/mio/core/contentui/render")
        assertTrue(renderDir.isDirectory, "Missing render directory: ${renderDir.absolutePath}")
        val rawChildKeyLoop = Regex("""\.children\.forEach[\s\S]{0,120}\bkey\s*\(""")
        val violations = renderDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .mapNotNull { file ->
                val stripped = stripComments(file.readText())
                if (rawChildKeyLoop.containsMatchIn(stripped)) file.relativeTo(root).path else null
            }
            .toList()
        assertTrue(
            violations.isEmpty(),
            "Nested DocumentBlock child loops must use ForEachKeyedBlock: $violations",
        )
    }

    @Test
    fun `全仓 UI 生产代码所有 Lazy items 调用必须显式传入 key 防滑屏无效重组`() {
        val root = repoRoot()
        val uiRoots = listOf(
            File(root, "app/src/main"),
            File(root, "feature"),
            File(root, "client/designsystem/src/main"),
            File(root, "client/contentui/src/main"),
            File(root, "client/editor/src/main"),
            File(root, "client/mediaview/src/main"),
        )
        val lazyItemsCall = Regex("""\bitems(?:Indexed)?\s*\(""")
        val keyArg = Regex("""\bkey\s*=""")
        val violations = mutableListOf<String>()
        for (dir in uiRoots) {
            if (!dir.isDirectory) continue
            dir.walkTopDown()
                .filter { file ->
                    file.isFile && file.extension == "kt" &&
                        !file.path.contains("${File.separator}src${File.separator}test${File.separator}") &&
                        !file.path.contains("${File.separator}src${File.separator}androidTest${File.separator}")
                }
                .forEach { file ->
                    val lines = stripComments(file.readText()).lines()
                    for (i in lines.indices) {
                        if (!lazyItemsCall.containsMatchIn(lines[i])) continue
                        val window = lines.subList(i, (i + 7).coerceAtMost(lines.size)).joinToString(" ")
                        if (!keyArg.containsMatchIn(window)) {
                            violations += "${file.relativeTo(root).path}:${i + 1}"
                        }
                    }
                }
        }
        assertTrue(
            violations.isEmpty(),
            "Every Lazy items/itemsIndexed call must specify an explicit stable key=: $violations",
        )
    }

    private fun repoRoot(): File {
        var cur: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (cur != null) {
            if (File(cur, "settings.gradle.kts").isFile) return cur
            cur = cur.parentFile
        }
        error("Could not locate repository root from ${System.getProperty("user.dir")}")
    }

    private fun stripComments(src: String): String =
        src.replace(Regex("""/\*[\s\S]*?\*/"""), "")
            .replace(Regex("""//[^\n]*"""), "")
}
