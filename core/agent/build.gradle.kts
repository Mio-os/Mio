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
    api(project(":core:model"))
    api(project(":core:domain"))
    api(project(":core:session"))
    // A2UI 流分裂器（自研愈合位，方案档案 D3）：TextDelta 管线截哨兵标签块
    implementation(project(":core:a2ui"))
    implementation(libs.kotlinx.coroutines.core)
    // ToolCall.arguments 是 JsonObject（编进事件载荷需要它可见）
    implementation(libs.kotlinx.serialization.json)
    // 纯 JVM 单测：回合/步进序列、steer、收口、取消、失败（不碰 Android）
    testImplementation(libs.junit.jupiter.api) // 显式压掉 kotlin-test-junit5 传递的 5.10.1（与 engine 6.1.3 对齐）
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}