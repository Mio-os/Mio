package com.mine.minechat.di

import com.mine.minechat.core.repository.di.repositoryModule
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

    @Test
    fun `反射装配目标不得带图外默认参——运行期注入器不认 Kotlin 默认值`() {
        val root = File("..").canonicalFile // 测试工作目录 = app 模块；上溯即仓库根
        val graph = runtimeGraphTypeNames()

        // 全仓源码扫描：反射装配调用点 + 类声明（拿 FQN）
        val ktFiles = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && !it.path.contains("build") }
            .toList()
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
    @OptIn(KoinInternalApi::class)
    private fun runtimeGraphTypeNames(): Set<String> {
        val umbrella: Module = module { includes(appModule, repositoryModule) }
        return umbrella.mappings.keys.mapNotNull { it.substringBefore("?") }.toSet()
    }
}
