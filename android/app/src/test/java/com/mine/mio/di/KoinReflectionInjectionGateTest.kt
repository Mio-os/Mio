package com.mine.mio.di

import org.junit.jupiter.api.Test
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.module.Module
import org.koin.dsl.module
import java.io.File
import kotlin.reflect.KClass
import kotlin.reflect.full.primaryConstructor

// 反射装配定向门禁：viewModelOf/singleOf/factoryOf 的目标构造**不得带图外默认参**。
// 根因（2026-11-08 实测定罪）：Koin 运行期注入器不认 Kotlin 默认值——optional 参数也去图里解析，缺绑定即崩；
// 而 koin-test 的 verify() 对 optional 参数放行（假阴性）。本门禁只查这一个精确形态，零误报面。
// 实现：源码扫描定位反射装配调用点 → 反射取目标构造 optional 参数 → 对拍 Koin 图可解性。
class KoinReflectionInjectionGateTest {

    private val injectionCall = Regex("""(?:viewModelOf|singleOf|factoryOf)\(::([A-Za-z0-9_]+)""")

    private fun resolveAndroidGradleRoot(): File {
        var cur: File? = File(".").canonicalFile
        while (cur != null) {
            val hasSettings = File(cur, "settings.gradle.kts").isFile
            val hasRequiredDirs = listOf("app", "api", "client", "feature", "platform")
                .all { File(cur, it).isDirectory }
            if (hasSettings && hasRequiredDirs) return cur
            cur = cur.parentFile
        }
        error("无法定位 Android Gradle 根项目目录（未找到同时含 settings.gradle.kts 与 app/api/client/feature/platform 的祖先目录，起点=${File(".").canonicalFile}）")
    }

    private fun scanKotlinSources(root: File): List<File> {
        val roots = listOf("app", "api", "client", "feature", "platform")
            .map { File(root, it) }
            .filter { it.isDirectory }
        val files = roots.flatMap { dir ->
            dir.walkTopDown()
                .onEnter { it.name != "build" && it.name != ".gradle" }
                .filter { it.isFile && it.extension == "kt" }
                .toList()
        }
        check(files.size > 100) {
            "KoinReflectionInjectionGateTest 防空转断言失败：在 $root 下仅扫到 ${files.size} 个 .kt 文件（预期 > 100）"
        }
        return files
    }

    @Test
    fun `反射装配目标不得带图外默认参——运行期注入器不认 Kotlin 默认值`() {
        val root = resolveAndroidGradleRoot()
        val graph = runtimeGraphTypeNames()

        // 全仓源码扫描：反射装配调用点 + 类声明（拿 FQN）
        val ktFiles = scanKotlinSources(root)
        val classFqnBySimple = mutableMapOf<String, String>()
        ktFiles.forEach { file ->
            val text = file.readText()
            Regex("""^package\s+([\w.]+)""", RegexOption.MULTILINE).find(text)?.let { pkg ->
                Regex("""^(?:@\w+\s+)*(?:internal\s+|private\s+|public\s+)?(?:data\s+|sealed\s+|abstract\s+|open\s+)*(?:class|object)\s+([A-Za-z0-9_]+)""", RegexOption.MULTILINE)
                    .findAll(text)
                    .forEach { m -> classFqnBySimple[m.groupValues[1]] = "${pkg.groupValues[1]}.${m.groupValues[1]}" }
            }
        }

        val violations = buildList {
            ktFiles.forEach { file ->
                injectionCall.findAll(file.readText()).forEach { call ->
                    val simple = call.groupValues[1]
                    val fqn = classFqnBySimple[simple] ?: return@forEach
                    val klass: KClass<*> = runCatching { Class.forName(fqn).kotlin }.getOrNull() ?: return@forEach
                    val optionalParams = klass.primaryConstructor?.parameters?.filter { it.isOptional } ?: return@forEach
                    optionalParams.forEach { p ->
                        val paramFqn = (p.type.classifier as? KClass<*>)?.qualifiedName ?: return@forEach
                        if (paramFqn !in graph) {
                            add(
                                "$simple 的构造默认参 ${p.name}: $paramFqn 不在 Koin 图内——" +
                                    "viewModelOf/singleOf 运行期会尝试解析它并崩溃（Koin 不认默认值）。" +
                                    "修法：改显式 viewModel { X(get(), …) } 工厂（${file.relativeTo(root)}）",
                            )
                        }
                    }
                }
            }
        }

        check(violations.isEmpty()) { "反射装配默认参门禁拦截 ${violations.size} 处：\n" + violations.joinToString("\n") }
    }

    // Koin 图内全部类型 FQN（伞模块与 startKoin 同源）。mappings 是 Koin 内部索引——门禁专用，升级 Koin 时留意。
    // ⚠ 两个坑（2026-11-10 实测定罪）：① mappings 只含本模块直接声明，includes 的传递闭包必须自己走
    // （includedModules 递归），否则子模块注册全部误判「图外」；② 键格式 = "FQN::限定符"（如
    // "…SelectionStore::_root_"），比对前必须 substringBefore("::") 剥限定符。
    @OptIn(KoinInternalApi::class)
    private fun runtimeGraphTypeNames(): Set<String> = buildSet {
        fun visit(module: Module) {
            addAll(module.mappings.keys)
            module.includedModules.forEach(::visit)
        }
        visit(module { includes(appModule, clientStorageModule, backendRouterModule) })
    }.mapNotNull { it.substringBefore("::").substringBefore("?") }.toSet() +
        // koin-android 在 startKoin(androidContext) 时隐式注册的平台类型——不在任何 module mappings，
        // 静态图看不见但运行期恒可解析（2026-11-10 实证：Context/Application 五处全为此形态）
        setOf("android.content.Context", "android.app.Application")

    // 显式工厂（viewModel/single/factory { X(get(), …) }）第二形态门禁：
    // 手写 get() 只能砸在**图内类型**的构造参上——砸在默认参（如 io: CoroutineDispatcher）上即运行期
    // No definition 崩溃（2026-11-10 插件详情页实证：PluginDetailViewModel(get(), get()) 第二个 get 解析
    // CoroutineDispatcher，全图无此定义）。对拍规则：前 N 个构造参（N = get() 个数）逐一核图。
    @Test
    fun `显式工厂get只能砸在图内类型上——多传一个砸默认参即崩溃`() {
        val root = resolveAndroidGradleRoot()
        val graph = runtimeGraphTypeNames()
        val factoryCall = Regex("""(?:viewModel|single|factory)\s*\{\s*([A-Za-z0-9_]+)\s*\(([^)]*)\)""")

        val ktFiles = scanKotlinSources(root)
        val classFqnBySimple = mutableMapOf<String, String>()
        ktFiles.forEach { file ->
            val text = file.readText()
            Regex("""^package\s+([\w.]+)""", RegexOption.MULTILINE).find(text)?.let { pkg ->
                Regex("""^(?:@\w+\s+)*(?:internal\s+|private\s+|public\s+)?(?:data\s+|sealed\s+|abstract\s+|open\s+)*(?:class|object)\s+([A-Za-z0-9_]+)""", RegexOption.MULTILINE)
                    .findAll(text)
                    .forEach { m -> classFqnBySimple[m.groupValues[1]] = "${pkg.groupValues[1]}.${m.groupValues[1]}" }
            }
        }

        val violations = buildList {
            ktFiles.forEach { file ->
                factoryCall.findAll(file.readText()).forEach { call ->
                    val simple = call.groupValues[1]
                    val args = call.groupValues[2]
                    val getCount = Regex("""\bget\(""").findAll(args).count()
                    if (getCount == 0) return@forEach
                    val fqn = classFqnBySimple[simple] ?: return@forEach
                    val klass: KClass<*> = runCatching { Class.forName(fqn).kotlin }.getOrNull() ?: return@forEach
                    val params = klass.primaryConstructor?.parameters ?: return@forEach
                    if (getCount > params.size) {
                        add("$simple 显式 get() $getCount 个超过构造参 ${params.size} 个（${file.relativeTo(root)}）")
                        return@forEach
                    }
                    params.take(getCount).forEach { p ->
                        val paramFqn = (p.type.classifier as? KClass<*>)?.qualifiedName ?: return@forEach
                        if (paramFqn !in graph) {
                            add(
                                "$simple 的第 ${p.index + 1} 参 ${p.name}: $paramFqn 不在 Koin 图内，" +
                                    "却被显式 get() 解析——运行期 No definition 崩溃。" +
                                    "修法：默认参（如 io 调度器）不传，让构造吃默认值（${file.relativeTo(root)}）",
                            )
                        }
                    }
                }
            }
        }

        check(violations.isEmpty()) { "显式工厂 get() 门禁拦截 ${violations.size} 处：\n" + violations.joinToString("\n") }
    }
}
