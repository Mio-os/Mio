plugins {
    alias(libs.plugins.kotlin.jvm)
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
    // 协议常量（哨兵标签）住 core:model；本模块零 Android 依赖，JVM 单测直跑。
    // ⚠ 替代关系（方案档案 D3）：谷歌日后发布 Kotlin Agent SDK 时本模块整体删除，
    //   换同接口 adapter——对外只暴露 A2uiStreamSplitter（流分裂）与 A2uiEnvelopeReader（信封读取）两个纯函数件。
    implementation(project(":core:model"))
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit.jupiter.api)
    testImplementation(kotlin("test"))
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}
