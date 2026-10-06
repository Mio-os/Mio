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
    // ===== 语法高亮引擎（自研轻量词法扫描器，2026-10-05 起零 vendored 代码；历史溯源见 NOTICE.md）=====
    // 零依赖纯 Kotlin/JVM：引擎与全部语言定义只用到 java.util.regex.Pattern，不触 Android / Compose
    // / 协程 / Koin。配色与 Compose 渲染在消费方（core:designsystem + feature:chat）。
    // 纯 JVM 单测（语法分词 golden + API 边界与并发守卫）
    testImplementation(kotlin("test"))
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    testLogging { showStandardStreams = true }
}