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

val repoRoot: File = rootProject.projectDir.parentFile.also { root ->
    check(File(root, "core/Cargo.toml").isFile && File(root, "tools/check_docs_and_contracts.py").isFile) {
        "android/ 必须位于 Mio 仓库根目录下，无法定位 repoRoot=$root"
    }
}

/**
 * **Compose 布局测试基建**（Robolectric / JVM，一次配置全模块生效）。
 *
 * ## 解决什么问题
 *
 * 布局期约束违反（双层竖向滚动 / 无限高度测量 / weight 用错 / `fillMaxSize` 落在无界容器）
 * 的**状态机是对的**，纯 VM 单测永远绿，真机一进页就崩（2026-10-30 语音详情页实证）。
 * 唯一替代是每页人肉走一遍——65 个骨架页走不完。
 *
 * 本块让**任何** Android library 模块都能直接写
 * `@RunWith(RobolectricTestRunner::class) class XxxLayoutTest { @get:Rule val compose = createComposeRule() }`，
 * 不需要各自配 build.gradle。
 *
 * ## 三处必配（缺一则整套失效或全红）
 *
 * 1. `isIncludeAndroidResources` —— Compose 布局要读 theme/dimen/strings；
 * 2. `ui-test-manifest` 必须是 **testImplementation**（不是 debugImplementation）——
 *    `createComposeRule()` 需要宿主 `ComponentActivity`，debugImplementation 只进
 *    debug APK，JVM 单测的 classpath 拿不到；
 * 3. **JVM 参数开模块口子**（Java 17+ 强封装）。缺了会全红：
 *    `IllegalAccessException: ... cannot access class jdk.internal.access.SharedSecrets`
 *    （Robolectric 要往 `FileDescriptor` 的私有 fd 字段塞值来伪造 Android 共享内存创建）。
 *
 * ## 为什么不是每个模块自己写
 *
 * 上面九项 JVM 参数抄 22 遍 = 抄错一处就有一个模块静默失效。统一在根上，
 * 加新模块时零配置。
 *
 * ⚠ 这些依赖全是 `testImplementation` / `testRuntimeOnly` ⇒ **不进 APK**（release 已实测无测试类）。
 */
subprojects {
    // 公共测试依赖 + JVM 参数（与 android 扩展类型无关的那一半）
    val applyTestSetup: Project.() -> Unit = {
        val libs = rootProject.extensions.getByType<VersionCatalogsExtension>().named("libs")
        dependencies {
            // BoM 必须在 test classpath 上：ui-test-junit4 / ui-test-manifest 的版本由它管。
            // 没引 Compose 的模块（如 client:audio）靠这一行才能解析出测试依赖的版本。
            add("testImplementation", platform(libs.findLibrary("androidx-compose-bom").get()))
            add("testImplementation", libs.findLibrary("androidx-ui-test-junit4").get())
            add("testImplementation", libs.findLibrary("androidx-ui-test-manifest").get())
            add("testImplementation", libs.findLibrary("robolectric").get())
            // Robolectric 的 runner 是 JUnit4 的，而全仓跑在 JUnit5 平台 ⇒ vintage 引擎桥接
            add("testRuntimeOnly", libs.findLibrary("junit-vintage-engine").get())
        }
        tasks.withType<Test>().configureEach {
            jvmArgs(
                "--add-exports=java.base/jdk.internal.access=ALL-UNNAMED",
                "--add-exports=java.base/jdk.internal.ref=ALL-UNNAMED",
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.text=ALL-UNNAMED",
                "--add-opens=java.base/java.nio=ALL-UNNAMED",
                "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
            )
        }
    }

    pluginManager.withPlugin("org.jetbrains.kotlin.plugin.compose") {
        extensions.configure<org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension>("composeCompiler") {
            stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose_stability.conf"))
            if (rootProject.providers.gradleProperty("composeCompilerReports").orNull == "true") {
                val reportDir = layout.buildDirectory.dir("compose_compiler")
                reportsDestination.set(reportDir)
                metricsDestination.set(reportDir)
            }
        }
    }

    pluginManager.withPlugin("com.android.library") {
        extensions.configure<com.android.build.api.dsl.LibraryExtension>("android") {
            testOptions { unitTests { isIncludeAndroidResources = true } }
            // 全仓统一 lint 配置（测试源集豁免见根 lint.xml）
            lint { lintConfig = rootProject.file("lint.xml") }
        }
        applyTestSetup()
    }
    // app 里也有套骨架的页（PromptInjectionScreen）
    pluginManager.withPlugin("com.android.application") {
        extensions.configure<com.android.build.api.dsl.ApplicationExtension>("android") {
            testOptions { unitTests { isIncludeAndroidResources = true } }
            lint { lintConfig = rootProject.file("lint.xml") }
        }
        applyTestSetup()
    }
}

/**
 * 行数门**机械校验**（规则权威 = `docs/guides/ops-and-build.md`）。
 *
 * 统计原始总行数，按源码目录区分生产与测试并分两档处理：
 * - **硬门（超即构建失败）**：生产 `.kt` **600** 行（含 `XxxScreen.kt`）；测试目录 `.kt` **800** 行；
 * - **提醒（超出需审查，只告警不阻断）**：生产 `.kt` **400** 行、`XxxScreen.kt` **250** 行（不重复告警）。
 * 单函数 / Composable 60 行同为审查提醒，需解析函数体、不做机械判定（保持任务无依赖、可裸跑）。
 *
 * 扫描面 = `android/{app,api,feature,client,platform}` 与 `core/{crates,platforms}`（跳过 `build/`、`.gradle/`、`target/`；`docs/` 不进编译面故不扫）。
 * 测试识别 = 按源码目录（`src/test*`、`src/androidTest*` 及 `app/baselineprofile/`），不按文件名。
 * 豁免 = ops.md §4.1 名册（renderengine vendored 原包名树、MCU 色彩移植树整树）。
 *
 * 跑法：`cd android; ./gradlew lineGate`（改代码后自查；不挂进 check 生命周期，避免拖慢日常构建）。
 */
tasks.register("lineGate") {
    group = "verification"
    description = "行数门机械校验：生产 .kt ≤600（400 提醒）/ 生产 .rs ≤800（600 提醒，不含 #[cfg(test)]）/ 测试 ≤800"

    val codeRoots = listOf("app", "api", "feature", "client", "platform")
    val rustRoots = listOf("core/crates", "core/platforms")
    val exemptPrefixes = listOf(
        // ops.md §4.1 名册：renderengine vendored（保留上游原包名）
        "client/renderengine/src/main/java/org/intellij/markdown/",
        // ops.md §4.1 名册：MCU 色彩移植树（整树 43 文件，与上游 1:1 对应，不拆）
        "client/color/src/main/java/com/mine/mio/core/designsystem/theme/color/",
    )
    val testSourceDirRegex = Regex("""(^|/)src/(test[^/]*|androidTest[^/]*|commonTest|jvmTest|androidUnitTest|androidInstrumentedTest)/""")
    val rustTestDirRegex = Regex("""(^|/)tests/""")
    val rustCfgTestRegex = Regex("""^\s*#\[cfg\(test\)\]""")
    val prodWarnLimit = 400
    val prodHardLimit = 600
    val rsProdWarnLimit = 600
    val rsProdHardLimit = 800
    val screenWarnLimit = 250
    val testHardLimit = 800

    doLast {
        val androidRoot = layout.projectDirectory.asFile
        val prodFiles = mutableListOf<Pair<String, Int>>()
        val testFiles = mutableListOf<Pair<String, Int>>()
        val rsProdFiles = mutableListOf<Pair<String, Int>>()
        val rsTestFiles = mutableListOf<Pair<String, Int>>()
        codeRoots.forEach { top ->
            val dir = File(androidRoot, top)
            check(dir.isDirectory) { "lineGate：Kotlin 扫描目录不存在：${dir.absolutePath}" }
            dir.walkTopDown()
                .onEnter { it.name != "build" && it.name != ".gradle" }
                .filter { it.isFile && it.extension == "kt" }
                .forEach { f ->
                    val rel = f.relativeTo(androidRoot).invariantSeparatorsPath
                    if (exemptPrefixes.any { rel.startsWith(it) }) return@forEach
                    val count = f.readLines().size
                    val isTest = testSourceDirRegex.containsMatchIn(rel) || rel.startsWith("app/baselineprofile/")
                    if (isTest) testFiles += rel to count else prodFiles += rel to count
                }
        }
        rustRoots.forEach { top ->
            val dir = File(repoRoot, top)
            check(dir.isDirectory) { "lineGate：Rust 扫描目录不存在：${dir.absolutePath}" }
            dir.walkTopDown()
                .onEnter { it.name != "target" }
                .filter { it.isFile && it.extension == "rs" }
                .forEach { f ->
                    val rel = f.relativeTo(repoRoot).invariantSeparatorsPath
                    val lines = f.readLines()
                    if (rustTestDirRegex.containsMatchIn(rel)) {
                        rsTestFiles += rel to lines.size
                    } else {
                        val testIdx = lines.indexOfFirst { rustCfgTestRegex.containsMatchIn(it) }
                        val prodCount = if (testIdx >= 0) testIdx else lines.size
                        rsProdFiles += rel to prodCount
                    }
                }
        }
        check(prodFiles.isNotEmpty()) {
            "lineGate：未扫描到任何生产 .kt 文件（androidRoot=$androidRoot），疑似路径配置失效"
        }
        check(testFiles.isNotEmpty()) {
            "lineGate：未扫描到任何测试 .kt 文件（androidRoot=$androidRoot），疑似路径配置失效"
        }
        check(rsProdFiles.isNotEmpty()) {
            "lineGate：未扫描到任何生产 .rs 文件（repoRoot=$repoRoot），疑似路径配置失效"
        }
        val prodHard = prodFiles.filter { (_, n) -> n > prodHardLimit }.sortedByDescending { it.second }
        val testHard = testFiles.filter { (_, n) -> n > testHardLimit }.sortedByDescending { it.second }
        val rsProdHard = rsProdFiles.filter { (_, n) -> n > rsProdHardLimit }.sortedByDescending { it.second }
        val rsTestHard = rsTestFiles.filter { (_, n) -> n > testHardLimit }.sortedByDescending { it.second }
        val screenSoft = prodFiles
            .filter { (p, n) -> p.endsWith("Screen.kt") && n in (screenWarnLimit + 1)..prodHardLimit }
            .sortedByDescending { it.second }
        val prodSoft = prodFiles
            .filter { (p, n) -> !p.endsWith("Screen.kt") && n in (prodWarnLimit + 1)..prodHardLimit }
            .sortedByDescending { it.second }
        val rsProdSoft = rsProdFiles
            .filter { (_, n) -> n in (rsProdWarnLimit + 1)..rsProdHardLimit }
            .sortedByDescending { it.second }

        screenSoft.forEach { (path, lines) ->
            logger.warn("lineGate ⚠ $lines 行（*Screen.kt 提醒 = $screenWarnLimit，超出需审查）: $path")
        }
        prodSoft.forEach { (path, lines) ->
            logger.warn("lineGate ⚠ $lines 行（生产 .kt 提醒 = $prodWarnLimit，超出需审查）: $path")
        }
        rsProdSoft.forEach { (path, lines) ->
            logger.warn("lineGate ⚠ $lines 行（生产 .rs 提醒 = $rsProdWarnLimit，单职责稳定可整留）: $path")
        }
        if (prodHard.isEmpty() && testHard.isEmpty() && rsProdHard.isEmpty() && rsTestHard.isEmpty()) {
            logger.lifecycle(
                "lineGate ✓ 硬门通过（实扫 .kt 生产 ${prodFiles.size} / 测试 ${testFiles.size}，.rs 生产 ${rsProdFiles.size} / 测试 ${rsTestFiles.size}）：" +
                    "生产 .kt ≤$prodHardLimit、生产 .rs ≤$rsProdHardLimit（不含 #[cfg(test)]）、测试 ≤$testHardLimit" +
                    "（豁免 ops.md §4.1；超提醒：.kt ${prodSoft.size} / Screen ${screenSoft.size} / .rs ${rsProdSoft.size}）"
            )
        } else {
            prodHard.forEach { (path, lines) -> logger.error("lineGate ✗ $lines 行（生产 .kt 硬门 = $prodHardLimit）: $path") }
            testHard.forEach { (path, lines) -> logger.error("lineGate ✗ $lines 行（测试 .kt 硬门 = $testHardLimit）: $path") }
            rsProdHard.forEach { (path, lines) -> logger.error("lineGate ✗ $lines 行（生产 .rs 硬门 = $rsProdHardLimit）: $path") }
            rsTestHard.forEach { (path, lines) -> logger.error("lineGate ✗ $lines 行（测试 .rs 硬门 = $testHardLimit）: $path") }
            throw GradleException(
                "lineGate：生产超硬门 .kt ${prodHard.size} / .rs ${rsProdHard.size}，测试超硬门 .kt ${testHard.size} / .rs ${rsTestHard.size}"
            )
        }
    }
}

tasks.register("agentBoundaryGate") {
    group = "verification"
    description = "Android 四层架构与无头边界门禁：禁止 :core:* 复辟、锁死 :api:* 纯 JVM 无头层级、:client:* / :platform:* 三层 DAG / :feature:* 单向依赖与零互依"
    doLast {
        val uiImport = Regex("""(?m)^\s*import\s+(androidx\.compose\.|androidx\.activity\.|androidx\.lifecycle\.|androidx\.core\.|android\.app\.Activity\b|com\.mine\.mio\.feature\.)""")
        val androidImport = Regex("""(?m)^\s*import\s+android\.""")
        val executionReference = Regex("""\bcom\.mine\.mio\.core\.(runtime|kernel|agent|flow\.execution)\.""")

        // 扫描全部非测试配置（覆盖 api/implementation/compileOnly/compileOnlyApi/runtimeOnly 及 debug*/release*/baseline* 变体，防变体配置旁路）
        fun Project.declaredProdProjectDeps(): Set<String> =
            configurations
                .filter { !it.name.contains("test", ignoreCase = true) }
                .flatMap { it.dependencies.withType<ProjectDependency>() }
                .map { it.path }
                .toSet()

        // 0) 防复辟红线 + 全工程命名空间穷举校验（防止直接 :core 或任意未登记顶层模块逃逸）
        val legacyCores = subprojects.filter { it.path == ":core" || it.path.startsWith(":core:") }
        check(legacyCores.isEmpty()) {
            "禁止复辟已退役 :core:* 模块：${legacyCores.map { it.path }}"
        }
        val containerParents = setOf(":api", ":client", ":platform", ":feature")
        for (mod in subprojects) {
            if (mod.path in containerParents) {
                check(!mod.file("build.gradle.kts").exists() && !mod.file("build.gradle").exists() && !mod.file("src").exists()) {
                    "容器父目录 ${mod.path} 禁止承载源码或构建脚本"
                }
                check(mod.declaredProdProjectDeps().isEmpty()) {
                    "容器父目录 ${mod.path} 禁止声明项目依赖"
                }
            } else {
                val validNamespace = mod.path == ":app" ||
                    mod.path == ":app:baselineprofile" ||
                    mod.path.startsWith(":api:") ||
                    mod.path.startsWith(":client:") ||
                    mod.path.startsWith(":platform:") ||
                    mod.path.startsWith(":feature:")
                check(validNamespace) {
                    "发现未授权顶层模块命名空间：${mod.path}（仅允许 :app / :app:baselineprofile / :api:* / :client:* / :platform:* / :feature:*）"
                }
            }
        }

        // 1) L0–L2 :api:* 必须为纯 kotlin.jvm 无头模块，源码零 android.*/UI，且严格服从层级依赖白名单
        val apiAllowedDeps = mapOf(
            ":api:model" to emptySet(),
            ":api:contract" to setOf(":api:model"),
            ":api:protocol" to setOf(":api:model"),
            ":api:remote" to setOf(":api:model", ":api:contract", ":api:protocol"),
        )
        val apis = subprojects.filter { it.path.startsWith(":api:") }
        check(apis.map { it.path }.toSet() == apiAllowedDeps.keys) {
            ":api:* 模块集合与四层架构契约不一致：actual=${apis.map { it.path }.sorted()} expected=${apiAllowedDeps.keys.sorted()}"
        }
        val headlessSeen = mutableSetOf<String>()
        fun visitApi(module: Project) {
            if (!headlessSeen.add(module.path)) return
            check(module.path in apiAllowedDeps) {
                "无头契约模块越界依赖非 :api:* 模块：${module.path}"
            }
            check(
                module.plugins.hasPlugin("org.jetbrains.kotlin.jvm") &&
                    !module.plugins.hasPlugin("com.android.library") &&
                    !module.plugins.hasPlugin("com.android.application") &&
                    !module.plugins.hasPlugin("org.jetbrains.kotlin.plugin.compose")
            ) {
                ":api:* 必须为纯 kotlin.jvm 无头模块且禁止 Compose 插件：${module.path}"
            }
            for (file in module.fileTree("src/main") { include("**/*.kt", "**/*.java") }) {
                val text = file.readText()
                check(!uiImport.containsMatchIn(text)) {
                    "无头 :api:* 模块引用 UI：${file.relativeTo(rootDir)}"
                }
                check(!androidImport.containsMatchIn(text)) {
                    "纯 JVM :api:* 模块引用 android.*：${file.relativeTo(rootDir)}"
                }
            }
            val declared = module.declaredProdProjectDeps()
            val allowed = apiAllowedDeps.getValue(module.path)
            val illegal = declared - allowed
            check(illegal.isEmpty()) {
                "${module.path} 越权依赖未授权模块：$illegal（仅允许 $allowed）"
            }
            declared.forEach { visitApi(project(it)) }
        }
        apis.forEach { visitApi(it) }

        // 2) L3A :client:* 仅允许依赖 :api:model、:api:contract 及同层 :client:*，
        //    且锁死三层无环色彩/风格包插件 DAG（精确白名单 + 内置 T-G01 正反例自检）：
        //    - :client:designsystem 仅允许 {:api:model, :client:datastore}（零依 color/stylepacks）；
        //    - :client:color 与 :client:stylepacks 互不可见且仅允许 {:api:model, :client:designsystem}；
        //    - 其余 :client:* 与全部 :feature:* 生产配置（含 debugImplementation 等所有非测试配置）严禁依赖 color/stylepacks；
        //    - 仅 :app 允许且必须装配三者。
        val clients = subprojects.filter { it.path.startsWith(":client:") }
        check(clients.isNotEmpty()) { "未发现任何 :client:* 模块" }
        val isolatedStyleModules = setOf(":client:color", ":client:stylepacks")

        fun validateStyleTierDag(moduleProdDeps: Map<String, Set<String>>): List<String> {
            val violations = mutableListOf<String>()
            val requiredStyleTierModules = setOf(":client:color", ":client:designsystem", ":client:stylepacks")
            val missing = requiredStyleTierModules - moduleProdDeps.keys
            if (missing.isNotEmpty()) {
                violations += "三层色彩/风格包架构核心模块缺失：$missing"
                return violations
            }
            val designSystemAllowed = setOf(":api:model", ":client:datastore")
            val pluginTierAllowed = setOf(":api:model", ":client:designsystem")
            for ((mod, declared) in moduleProdDeps) {
                when {
                    mod == ":client:designsystem" -> {
                        val illegal = declared - designSystemAllowed
                        if (illegal.isNotEmpty()) {
                            violations += "L2A 契约核心 :client:designsystem 越权依赖 $illegal（仅允许 $designSystemAllowed）"
                        }
                    }
                    mod == ":client:color" -> {
                        val illegal = declared - pluginTierAllowed
                        if (illegal.isNotEmpty()) {
                            violations += "L1 独立色彩引擎 :client:color 越权依赖 $illegal（仅允许 $pluginTierAllowed）"
                        }
                    }
                    mod == ":client:stylepacks" -> {
                        val illegal = declared - pluginTierAllowed
                        if (illegal.isNotEmpty()) {
                            violations += "L2B 风格包插件 :client:stylepacks 越权依赖 $illegal（仅允许 $pluginTierAllowed）"
                        }
                    }
                    mod.startsWith(":client:") -> {
                        val forbidden = declared.intersect(isolatedStyleModules)
                        if (forbidden.isNotEmpty()) {
                            violations += "消费端共享模块 $mod 生产配置严禁绕过 :client:designsystem 直依 $forbidden"
                        }
                    }
                    mod.startsWith(":feature:") -> {
                        val forbidden = declared.intersect(isolatedStyleModules)
                        if (forbidden.isNotEmpty()) {
                            violations += "功能页面 $mod 生产配置严禁直依 $forbidden"
                        }
                    }
                }
            }
            val appDeps = moduleProdDeps[":app"].orEmpty()
            val missingAppWiring = requiredStyleTierModules - appDeps
            if (missingAppWiring.isNotEmpty()) {
                violations += "唯一装配宿主 :app 缺失三层色彩/风格包模块装配依赖：$missingAppWiring"
            }
            return violations
        }

        fun verifyStyleTierDagSelfTests(validator: (Map<String, Set<String>>) -> List<String>) {
            val validGraph = mapOf(
                ":app" to setOf(":client:color", ":client:designsystem", ":client:stylepacks"),
                ":client:designsystem" to setOf(":api:model", ":client:datastore"),
                ":client:color" to setOf(":api:model", ":client:designsystem"),
                ":client:stylepacks" to setOf(":api:model", ":client:designsystem"),
                ":client:contentui" to setOf(":api:model", ":client:designsystem"),
                ":feature:chat" to setOf(":api:model", ":client:designsystem"),
            )
            check(validator(validGraph).isEmpty()) {
                "T-G01 自检失败：合法三层 DAG 应通过，实际报错=${validator(validGraph)}"
            }
            val negativeCases = listOf(
                "feature_depends_on_color" to (validGraph + (":feature:chat" to setOf(":client:designsystem", ":client:color"))),
                "feature_depends_on_stylepacks" to (validGraph + (":feature:chat" to setOf(":client:designsystem", ":client:stylepacks"))),
                "designsystem_depends_on_color" to (validGraph + (":client:designsystem" to setOf(":api:model", ":client:datastore", ":client:color"))),
                "designsystem_depends_on_stylepacks" to (validGraph + (":client:designsystem" to setOf(":api:model", ":client:datastore", ":client:stylepacks"))),
                "color_depends_on_stylepacks" to (validGraph + (":client:color" to setOf(":api:model", ":client:designsystem", ":client:stylepacks"))),
                "stylepacks_depends_on_color" to (validGraph + (":client:stylepacks" to setOf(":api:model", ":client:designsystem", ":client:color"))),
                "sibling_client_depends_on_color" to (validGraph + (":client:contentui" to setOf(":client:designsystem", ":client:color"))),
                "app_missing_wiring" to (validGraph + (":app" to setOf(":client:designsystem"))),
            )
            for ((label, mutated) in negativeCases) {
                check(validator(mutated).isNotEmpty()) {
                    "T-G01 自检失败：负向变异 `$label` 未被 validateStyleTierDag 拦截"
                }
            }
        }

        verifyStyleTierDagSelfTests(::validateStyleTierDag)

        for (client in clients) {
            val declared = client.declaredProdProjectDeps()
            val illegal = declared.filterNot { dep ->
                dep == ":api:model" || dep == ":api:contract" || (dep.startsWith(":client:") && dep != client.path)
            }
            check(illegal.isEmpty()) {
                "共享客户端层 ${client.path} 越权依赖：$illegal（严禁依赖 :api:remote/:api:protocol/:platform:*/:feature:*/:app）"
            }
        }
        val actualProdDeps = subprojects.associate { it.path to it.declaredProdProjectDeps() }
        val styleDagViolations = validateStyleTierDag(actualProdDeps)
        check(styleDagViolations.isEmpty()) {
            "三层色彩/风格包 DAG 违规：\n" + styleDagViolations.joinToString("\n")
        }

        // 3) L3B :platform:* 严格 5 模块 + 3 层无环 DAG 白名单，严禁触碰 :client:* / :feature:* / :api:remote / :api:protocol / :app
        val platformAllowedDeps = mapOf(
            ":platform:tools" to setOf(":api:model", ":api:contract"),
            ":platform:mobile" to setOf(":api:model", ":api:contract"),
            ":platform:container" to setOf(":api:model", ":api:contract"),
            ":platform:browser" to setOf(":api:model", ":api:contract", ":platform:tools"),
            ":platform:rustcore" to setOf(":api:model", ":api:contract", ":platform:browser", ":platform:mobile", ":platform:tools"),
        )
        val platforms = subprojects.filter { it.path.startsWith(":platform:") }
        check(platforms.map { it.path }.toSet() == platformAllowedDeps.keys) {
            ":platform:* 模块集合与 9 域宿主机契约不一致：actual=${platforms.map { it.path }.sorted()} expected=${platformAllowedDeps.keys.sorted()}"
        }
        for (platform in platforms) {
            val declared = platform.declaredProdProjectDeps()
            val allowed = platformAllowedDeps.getValue(platform.path)
            val illegal = declared - allowed
            check(illegal.isEmpty()) {
                "平台插头模块 ${platform.path} 越权依赖：$illegal（仅允许 $allowed）"
            }
        }

        // 4) L4 :feature:* 禁止互依、禁止直连 :api:remote/:api:protocol/:app，且仅允许唯一显式白名单 :feature:browser -> :platform:browser
        val featurePlatformWhitelist = mapOf(
            ":feature:browser" to setOf(":platform:browser"),
        )
        val features = subprojects.filter { it.path.startsWith(":feature:") }
        check(features.isNotEmpty()) { "未发现任何 :feature:* 模块" }
        for (feature in features) {
            for (file in feature.fileTree("src/main") { include("**/*.kt", "**/*.java") }) {
                check(!executionReference.containsMatchIn(file.readText())) {
                    "功能页面引用已退役执行实现：${file.relativeTo(rootDir)}"
                }
            }
            val declared = feature.declaredProdProjectDeps()
            val allowedPlatforms = featurePlatformWhitelist[feature.path].orEmpty()
            val illegal = declared.filterNot { dep ->
                dep == ":api:model" ||
                    dep == ":api:contract" ||
                    (dep.startsWith(":client:") && dep !in isolatedStyleModules) ||
                    dep in allowedPlatforms
            }
            check(illegal.isEmpty()) {
                "功能页面 ${feature.path} 越权依赖：$illegal（严禁 feature 互依、直连 :api:remote/:api:protocol/:app、生产配置直连 :client:color/:client:stylepacks 或白名单外 :platform:*）"
            }
        }

        logger.lifecycle(
            "agentBoundaryGate ✓ 四层架构门禁通过：${apis.size} 个 :api:* 模块、" +
                "${clients.size} 个 :client:* 模块、${platforms.size} 个 :platform:* 模块、" +
                "${features.size} 个 :feature:* 模块全部合规（零 :core:* 复辟）"
        )
    }
}

tasks.register("architectureBoundaryGate") {
    group = "verification"
    description = "Android 四层架构边界门禁（agentBoundaryGate 别名）"
    dependsOn("agentBoundaryGate")
}

val pyExe = if (System.getProperty("os.name").lowercase().contains("win")) "python" else "python3"

/**
 * 尺寸槽位与防魔法数机械门禁（规则权威 = `docs/guides/ui-rules.md`）：
 * - 禁止在生产 Composable / 函数体 / 类体与内联 Lambda 内直接裸写非零 `.dp` / `.sp` / `Dp(...)` 魔法字面量；
 * - 全局风格共享量走 `MaterialTheme.mioSpacing` / `mioShapes` / `mioIcons` / `mioControls` / `mioBorders` / `typography` 或 `Dimens`；
 * - 允许文件顶层、顶层 `object` 或 `companion object` 内以命名 `private val` 定义 L3 组件私有几何与 L4 算法阈值（零误杀组件私有变量）。
 *
 * 完整词法级扫描器见 `tools/dimens_gate.py`（配套正反例行为自测见 `tools/test_gates.py`）。
 * 跑法：`cd android; ./gradlew dimensGate`（已并入 qualityCheck）。
 */
tasks.register<Exec>("popoverGate") {
    group = "verification"
    description = "浮层收口门：DropdownMenu / MioDropdownMenu（含别名/通配/全限定）必须在非 @Preview 生产代码中配套 AppPopover（tools/popover_gate.py）"
    workingDir = repoRoot
    commandLine(pyExe, File(repoRoot, "tools/popover_gate.py").absolutePath)
}

tasks.register<Exec>("dimensGate") {
    group = "verification"
    description = "尺寸槽位门禁：禁止生产函数体内裸写非零 .dp/.sp/Dp(...) 魔法数（tools/dimens_gate.py）"
    workingDir = repoRoot
    commandLine(pyExe, File(repoRoot, "tools/dimens_gate.py").absolutePath)
}

tasks.register<Exec>("styleSocketGate") {
    group = "verification"
    description = "CPU 风格插槽门禁：禁止业务模块裸调未接插槽 M3 控件、禁止按具体风格 ID/基底分支（tools/style_socket_gate.py）"
    workingDir = repoRoot
    commandLine(pyExe, File(repoRoot, "tools/style_socket_gate.py").absolutePath)
}

tasks.register<Exec>("docGate") {
    group = "verification"
    description = "权威文档与护栏门禁：目录白名单、CLAUDE/AGENTS 根规则、.agents/rules 与 skills 强校验、索引双向同步与零断链（tools/check_docs_and_contracts.py --docs）"
    workingDir = repoRoot
    commandLine(pyExe, File(repoRoot, "tools/check_docs_and_contracts.py").absolutePath, "--docs")
}

tasks.register<Exec>("contractGate") {
    group = "verification"
    description = "跨端协议契约门禁：机械校验 Rust / Kotlin / Desktop 能力词典、SSE 作用域、线协议枚举、单源限值与 SQLite 核心表一致性"
    workingDir = repoRoot
    commandLine(pyExe, File(repoRoot, "tools/check_docs_and_contracts.py").absolutePath, "--contracts")
}

tasks.register<Exec>("hygieneGate") {
    group = "verification"
    description = "反静默吞错与诊断卫生门禁：禁止无 .onFailure 吞错、空 catch 块及核心 crate 丢弃子进程 stderr"
    workingDir = repoRoot
    commandLine(pyExe, File(repoRoot, "tools/check_docs_and_contracts.py").absolutePath, "--hygiene")
}

/**
 * 质量门（P1-3）：一条命令跑完 `lineGate` + **全模块 lint** + **全模块单测**。
 *
 * 为什么不是 `check`：`check` 不聚合子项目、也不含 lineGate；本地 git 无 CI，这就是本机的 CI。
 * 跑法：`./gradlew qualityCheck`。pre-commit 建议只挂 `lineGate lint`（单测留给提交前手动）。
 */
tasks.register("qualityCheck") {
    group = "verification"
    description = "本机质量门：lineGate + 全模块 lint + 全模块单测"
}

gradle.projectsEvaluated {
    val lintTasks = subprojects.mapNotNull { it.tasks.findByName("lint")?.path }
    val testTasks = subprojects.mapNotNull { p ->
        when {
            p.plugins.hasPlugin("com.android.library") || p.plugins.hasPlugin("com.android.application") ->
                "${p.path}:testDebugUnitTest"
            p.plugins.hasPlugin("org.jetbrains.kotlin.jvm") -> "${p.path}:test"
            else -> null
        }
    }
    tasks.named("qualityCheck") {
        dependsOn("lineGate")
        dependsOn("popoverGate")
        dependsOn("dimensGate")
        dependsOn("styleSocketGate")
        dependsOn("agentBoundaryGate")
        dependsOn("docGate")
        dependsOn("contractGate")
        dependsOn("hygieneGate")
        dependsOn(lintTasks)
        dependsOn(testTasks)
        dependsOn(":client:designsystem:testReleaseUnitTest")
        dependsOn(":client:stylepacks:testReleaseUnitTest")
    }
}