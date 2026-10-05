plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // ===== 语法高亮引擎（vendored 移植件，包名已统一为 com.mine.minechat.core.highlight）=====
    // 零依赖纯 Kotlin/JVM：内核与全部语法只用到 java.util.regex.Pattern，不触 Android / Compose
    // / 协程 / Koin（见 NOTICE.md）。配色与 Compose 渲染在消费方（core:designsystem + feature:chat）。
    // 移植链（2026-09-23 逐文件核实）：highlight.js 11.11.1(BSD-3) → RikkaHub me.rerere.highlight(AGPL-3.0，
    //   Kotlin 移植的作者) → MR cn.mine.highlight(仅改包名) → 本项目。本项目按「core 模块包名一律
    //   com.mine.minechat.core.<模块名>」于 2026-09-23 全量改名（**不留 vendored 例外**——例外会自我复制成
    //   技术债）。rebase 时须重放该改名，见 NOTICE.md ⑥；因此本模块已无任何文件与上游逐字节一致
    //   （均有 package/import 改写）。
    // 纯 JVM 单测（语法分词 golden，见 NOTICE.md 回归门）
    testImplementation(kotlin("test"))
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    testLogging { showStandardStreams = true }
}