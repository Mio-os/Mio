plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.ksp) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.baselineprofile) apply false
}

/**
 * 行数门**机械校验**（规则权威 = `design/claude/ui-rules.md` §3.3；豁免名册 = `design/claude/ops.md` §4.1）。
 *
 * 规则分两档，本任务如实分档处理：
 * - 单 `.kt` **300** 行 = **硬门** ⇒ 超了**构建失败**（必须拆文件）；
 * - `XxxScreen.kt` **200** 行 = **软上限**（"超出即重构"）⇒ 超了只**告警**并列出，不阻断构建。
 * 单 Composable 60 行同为软上限，但需解析函数体、不做机械判定（保持本任务无依赖、可裸跑）。
 *
 * 扫描面 = `app/`、`feature/`、`core/` 三个代码区（跳过 `build/`、`.gradle/`；`design/` 不进编译面故不扫）。
 * 豁免 = ops.md §4.1 名册（renderengine vendored 原包名树、MCU 色彩移植树整树）。
 *
 * 跑法：`./gradlew lineGate`（改代码后自查；不挂进 check 生命周期，避免拖慢日常构建）。
 */
tasks.register("lineGate") {
    group = "verification"
    description = "行数门机械校验：第一方单 .kt ≤300 行（硬，超即失败）；*Screen.kt ≤200 行（软，超即告警）"

    val codeRoots = listOf("app", "feature", "core")
    val exemptPrefixes = listOf(
        // ops.md §4.1 名册：renderengine vendored（保留上游原包名）
        "core/renderengine/src/main/java/org/intellij/markdown/",
        // ops.md §4.1 名册：MCU 色彩移植树（整树 43 文件，与上游 1:1 对应，不拆）
        "core/designsystem/src/main/java/com/mine/minechat/core/designsystem/theme/color/",
    )
    val fileLimit = 300
    val screenLimit = 200

    doLast {
        val root = layout.projectDirectory.asFile
        val all = mutableListOf<Pair<String, Int>>() // 路径 / 行数
        codeRoots.forEach { top ->
            val dir = File(root, top)
            if (!dir.isDirectory) return@forEach
            dir.walkTopDown()
                .onEnter { it.name != "build" && it.name != ".gradle" }
                .filter { it.isFile && it.extension == "kt" }
                .forEach { f ->
                    val rel = f.relativeTo(root).invariantSeparatorsPath
                    if (exemptPrefixes.none { rel.startsWith(it) }) all += rel to f.readLines().size
                }
        }
        // 硬门：单 .kt 300 行（超即失败）
        val hard = all.filter { (_, n) -> n > fileLimit }.sortedByDescending { it.second }
        // 软上限：XxxScreen.kt 200 行（"超出即重构"，只告警不阻断）
        val soft = all.filter { (p, n) -> p.endsWith("Screen.kt") && n in (screenLimit + 1)..fileLimit }
            .sortedByDescending { it.second }
        soft.forEach { (path, lines) ->
            logger.warn("lineGate ⚠ $lines 行（软上限 = $screenLimit，超出即重构）: $path")
        }
        if (hard.isEmpty()) {
            logger.lifecycle(
                "lineGate ✓ 硬门通过：第一方单 .kt 全部 ≤$fileLimit 行" +
                    "（豁免 ops.md §4.1 名册；另有 ${soft.size} 个 *Screen.kt 超软上限 $screenLimit 行，见上）"
            )
        } else {
            hard.forEach { (path, lines) -> logger.error("lineGate ✗ $lines 行（硬门 = $fileLimit）: $path") }
            throw GradleException(
                "lineGate：${hard.size} 个文件超单 .kt 硬门 $fileLimit 行（超即必须拆文件）；" +
                    "另 ${soft.size} 个 *Screen.kt 超软上限 $screenLimit 行（超出即重构，见 warn 清单）"
            )
        }
    }
}