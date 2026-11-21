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
    // JS 引擎：Maven Central 单坐标、零 NDK、纯 JVM 可单测（插件生态方案 D3）
    api(libs.rhino)
    // Tool 接口与 ToolDefinition（插件工具以 ToolSource.PLUGIN 进目录）
    api(project(":core:domain"))
    // manifest.json 解析
    implementation(libs.kotlinx.serialization.json)
    // StateFlow（插件清单流）
    implementation(libs.kotlinx.coroutines.core)
    // 纯 JVM 单测：样例执行 / 沙箱逃逸攻防 / 指令预算与超时 / manifest·manager·tool 契约（不碰 Android）
    testImplementation(libs.junit.jupiter.api)
    testImplementation(kotlin("test"))
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}
