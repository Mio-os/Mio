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
    // SkillRepository 接口 + SKILL_TOOL_ID（工具组 id 常量住 core:domain）
    api(project(":core:domain"))
    // SkillSummary/SkillFileEntry 领域模型（经 core:domain 传递可见）
    implementation(project(":core:model"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation("org.yaml:snakeyaml:2.6")
    // 纯 JVM 单测：frontmatter 解析 / 仓库契约与越界守卫 / 工具面（临时目录）
    testImplementation(libs.junit.jupiter.api)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}
