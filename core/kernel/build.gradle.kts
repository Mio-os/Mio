plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.pitest)
    `java-library`
    `java-test-fixtures`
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
    api(project(":core:agent"))
    implementation(libs.kotlinx.coroutines.core)
    // 事件 payload / 工具参数都是 JsonObject（ToolDispatcher 契约需要）
    implementation(libs.kotlinx.serialization.json)
    // 纯 JVM 单测：调度/排队/取消/并发（不碰 Android）
    testFixturesImplementation(libs.kotlinx.coroutines.core)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.kotest.property.jvm)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    pitest(libs.pitest.kotlin.plugin)
}

pitest {
    pitestVersion.set("1.23.0")
    junit5PluginVersion.set("1.2.3")
    useClasspathFile.set(true)
    timestampedReports.set(false)
    outputFormats.set(listOf("XML", "HTML"))
    targetClasses.set(listOf("com.mine.mio.core.kernel.*"))
    avoidCallsTo.set(setOf("kotlin.jvm.internal", "kotlinx.coroutines", "kotlin.coroutines"))
    threads.set(2)
}

tasks.test {
    useJUnitPlatform()
}