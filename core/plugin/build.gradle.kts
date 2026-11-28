plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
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
    // Tool 接口与 ToolDefinition（插件工具以 ToolSource.PLUGIN 进目录）
    api(project(":core:domain"))
    // manifest.json 解析与异步桥载荷编解码
    implementation(libs.kotlinx.serialization.json)
    // StateFlow 与协程异步桥接
    implementation(libs.kotlinx.coroutines.core)

    // 桌面 JVM 单测：清单校验 / 存储 / WebSocket 托管 / 权限门控桥 / NodeJsSandboxEngine / 管理器与工具契约
    testImplementation(libs.junit.jupiter.api)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}
